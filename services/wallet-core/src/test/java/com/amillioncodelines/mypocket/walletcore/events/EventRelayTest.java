package com.amillioncodelines.mypocket.walletcore.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import com.amillioncodelines.mypocket.walletcore.SwitchableEventPublisher;
import com.amillioncodelines.mypocket.walletcore.events.application.EventRelay;
import com.amillioncodelines.mypocket.walletcore.ledger.application.Ledger;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import com.amillioncodelines.mypocket.walletcore.user.application.LoginService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService.Registration;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class EventRelayTest {

    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired
    MockMvc mockMvc;

    @Autowired
    RegistrationService registrationService;

    @Autowired
    LoginService loginService;

    @Autowired
    Ledger ledger;

    @Autowired
    SystemWallets systemWallets;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    JsonMapper json;

    @Autowired
    ConsumerFactory<String, String> consumers;

    @Autowired
    SwitchableEventPublisher publisher;

    @Autowired
    MeterRegistry meters;

    @AfterEach
    void kafkaBack() {
        publisher.failing(false);
    }

    @Test
    @DisplayName(
            "E2, E3: transfers are published to wallet.transfers in commit order, keyed by the sender, in the event envelope")
    void transfersArePublishedInOrder() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");

        for (var amount : List.of("1.00", "2.00", "3.00")) {
            transfer(ana, ars(bruno), amount);
        }

        var records = await().atMost(WAIT).until(() -> publishedFor(ars(ana)), found -> found.size() == 3);
        assertThat(records)
                .extracting(record -> payload(record).get("amount").asString())
                .containsExactly("1.00", "2.00", "3.00");
        var first = json.readTree(records.getFirst().value());
        var outboxId = jdbc.queryForObject(
                "select id from outbox_events where aggregate_key = ? order by seq limit 1", UUID.class, ars(ana).id());
        assertThat(first.get("eventId").asString()).isEqualTo(outboxId.toString());
        assertThat(first.get("type").asString()).isEqualTo("TransferCompleted");
        assertThat(first.get("version").asInt()).isEqualTo(1);
        assertThat(first.get("occurredAt").asString()).isNotBlank();
        assertThat(first.get("payload").get("destinationWalletId").asString())
                .isEqualTo(ars(bruno).id().toString());
        await().atMost(WAIT).until(() -> pendingOf(ars(ana)) == 0);
    }

    @Test
    @DisplayName("E5: transfers go on while Kafka is unreachable, and their events go out in order once it is back")
    void eventsWaitWhileKafkaIsDown() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");
        publisher.failing(true);

        transfer(ana, ars(bruno), "1.00");
        transfer(ana, ars(bruno), "2.00");
        Thread.sleep(1_000);
        assertThat(pendingOf(ars(ana))).isEqualTo(2);

        publisher.failing(false);
        var records = await().atMost(WAIT).until(() -> publishedFor(ars(ana)), found -> found.size() == 2);
        assertThat(records)
                .extracting(record -> payload(record).get("amount").asString())
                .containsExactly("1.00", "2.00");
    }

    @Test
    @DisplayName("O5: the events waiting to be published and the age of the oldest are read from the database")
    void countsPendingEvents() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");
        publisher.failing(true);

        transfer(ana, ars(bruno), "1.00");
        jdbc.update(
                "update outbox_events set created_at = created_at - interval '1 hour' where aggregate_key = ?",
                ars(ana).id());
        assertThat(pendingEvents()).isGreaterThanOrEqualTo(1);
        assertThat(oldestPendingEventAge(TimeUnit.MINUTES)).isGreaterThanOrEqualTo(60);

        publisher.failing(false);
        await().atMost(WAIT).until(this::pendingEvents, pending -> pending == 0);
        assertThat(oldestPendingEventAge(TimeUnit.MINUTES)).isZero();
    }

    @Test
    @DisplayName("E3: the order of a wallet's events does not depend on the clock of the instance that wrote them")
    void orderDoesNotDependOnClocks() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");
        publisher.failing(true);

        transfer(ana, ars(bruno), "1.00");
        // The first transfer was handled by an instance whose clock runs 1 s ahead of the next one's.
        jdbc.update(
                "update outbox_events set created_at = created_at + interval '1 second' where aggregate_key = ?",
                ars(ana).id());
        transfer(ana, ars(bruno), "2.00");

        publisher.failing(false);
        var records = await().atMost(WAIT).until(() -> publishedFor(ars(ana)), found -> found.size() == 2);
        assertThat(records)
                .extracting(record -> payload(record).get("amount").asString())
                .containsExactly("1.00", "2.00");
    }

    @Test
    @DisplayName("E3: one relay pass at a time; an event committed while another pass holds the lock goes out after it")
    void onePassAtATime() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");

        try (var connection = dataSource.getConnection()) {
            try (var lock = connection.createStatement()) {
                lock.execute("select pg_advisory_lock(" + EventRelay.RELAY_LOCK + ")");
            }
            try {
                transfer(ana, ars(bruno), "1.00");
                Thread.sleep(1_000);
                assertThat(pendingOf(ars(ana))).isEqualTo(1);
            } finally {
                try (var unlock = connection.createStatement()) {
                    unlock.execute("select pg_advisory_unlock(" + EventRelay.RELAY_LOCK + ")");
                }
            }
        }
        await().atMost(WAIT).until(() -> pendingOf(ars(ana)) == 0);
        assertThat(publishedFor(ars(ana))).hasSize(1);
    }

    private List<ConsumerRecord<String, String>> publishedFor(Wallet wallet) {
        try (var consumer = consumers.createConsumer("relay-test-" + UUID.randomUUID(), null)) {
            var partitions = consumer.partitionsFor("wallet.transfers").stream()
                    .map(info -> new TopicPartition(info.topic(), info.partition()))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            var end = consumer.endOffsets(partitions);
            var found = new ArrayList<ConsumerRecord<String, String>>();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < end.get(p))) {
                for (var record : consumer.poll(Duration.ofMillis(500))) {
                    if (record.key().equals(wallet.id().toString())) {
                        found.add(record);
                    }
                }
            }
            return found;
        }
    }

    private JsonNode payload(ConsumerRecord<String, String> record) {
        return json.readTree(record.value()).get("payload");
    }

    private double pendingEvents() {
        return meters.get("mypocket.outbox.pending").gauge().value();
    }

    private double oldestPendingEventAge(TimeUnit unit) {
        return meters.get("mypocket.outbox.pending.age").timeGauge().value(unit);
    }

    private long pendingOf(Wallet wallet) {
        return jdbc.queryForObject(
                "select count(*) from outbox_events where aggregate_key = ? and published_at is null",
                Long.class,
                wallet.id());
    }

    private void transfer(Registration from, Wallet to, String amount) throws Exception {
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, bearer(from))
                        .header("Idempotency-Key", "key-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceWalletId": "%s", "destinationAccountNumber": "%s", "amount": "%s"}
                                """.formatted(ars(from).id(), to.accountNumber(), amount)))
                .andExpect(status().isCreated());
    }

    private void fund(Wallet wallet, String amount) {
        tx.executeWithoutResult(status -> ledger.move(
                TransactionType.CASH_IN,
                Money.of(amount, wallet.currency()),
                null,
                systemWallets.id(SystemPurpose.EXTERNAL, wallet.currency()),
                wallet.id()));
    }

    private Registration register() {
        return registrationService.registerCustomer("relay-" + UUID.randomUUID() + "@example.com", "secret-pass");
    }

    private static Wallet ars(Registration registration) {
        return registration.wallets().stream()
                .filter(w -> w.currency() == Currency.ARS)
                .findFirst()
                .orElseThrow();
    }

    private String bearer(Registration registration) {
        return "Bearer "
                + loginService.login(registration.user().email(), "secret-pass").value();
    }
}
