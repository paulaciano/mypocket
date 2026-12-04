package com.amillioncodelines.mypocket.walletcore.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import com.amillioncodelines.mypocket.walletcore.events.infrastructure.KafkaTopics;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService.Registration;
import com.amillioncodelines.mypocket.walletcore.user.infrastructure.UserRepository;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletClosing;
import com.amillioncodelines.mypocket.walletcore.wallet.application.WalletStatusChanges;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.ChangedBy;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletStatusChangeRepository;
import java.time.Duration;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class FraudAlertTest {

    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    JsonMapper json;

    @Autowired
    RegistrationService registrationService;

    @Autowired
    UserRepository users;

    @Autowired
    SystemWallets systemWallets;

    @Autowired
    WalletStatusChanges statusChanges;

    @Autowired
    WalletClosing closing;

    @Autowired
    WalletStatusChangeRepository changes;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Test
    @DisplayName(
            "E4, W6, W13, W14: an alert restricts the wallet, recorded as the fraud detector with the rule and detail as"
                    + " reason; only the rule is logged")
    void alertRestrictsWallet(CapturedOutput output) throws Exception {
        var wallet = ars(register());

        send(
                wallet.id(),
                alert(UUID.randomUUID(), wallet.id(), "DEBIT_BLOCKED", "TRANSFER_RATE", "11 transfers in 60 s"));
        awaitStatus(wallet, WalletStatus.DEBIT_BLOCKED);
        send(wallet.id(), alert(UUID.randomUUID(), wallet.id(), "FROZEN", "AMOUNT_SPIKE", "10x the usual amount"));
        awaitStatus(wallet, WalletStatus.FROZEN);

        var history = changes.findByWalletIdOrderByCreatedAtAscIdAsc(wallet.id());
        assertThat(history)
                .extracting(change -> change.previousStatus(), change -> change.newStatus(), change -> change.reason())
                .containsExactly(
                        tuple(WalletStatus.ACTIVE, WalletStatus.DEBIT_BLOCKED, "TRANSFER_RATE: 11 transfers in 60 s"),
                        tuple(WalletStatus.DEBIT_BLOCKED, WalletStatus.FROZEN, "AMOUNT_SPIKE: 10x the usual amount"));
        assertThat(history).allSatisfy(change -> {
            assertThat(change.changedByRole()).isEqualTo(ChangedBy.FRAUD_DETECTOR);
            assertThat(change.changedBy()).isNull();
        });
        assertThat(output.getOut())
                .contains("(TRANSFER_RATE) for wallet " + wallet.id())
                .contains("(AMOUNT_SPIKE) for wallet " + wallet.id())
                .doesNotContain("11 transfers in 60 s")
                .doesNotContain("10x the usual amount");
    }

    @Test
    @DisplayName("W6: an alert never relaxes a wallet, and has no effect on a closed one")
    void alertNeverRelaxes() throws Exception {
        var ana = register();
        var frozen = ars(ana);
        var closed = usd(ana);
        var sentinel = ars(register());
        send(frozen.id(), alert(UUID.randomUUID(), frozen.id(), "FROZEN", "RULE_A", "first"));
        awaitStatus(frozen, WalletStatus.FROZEN);
        closing.close(ana.user().id(), closed.id());

        send(frozen.id(), alert(UUID.randomUUID(), frozen.id(), "DEBIT_BLOCKED", "RULE_B", "less restrictive"));
        send(frozen.id(), alert(UUID.randomUUID(), frozen.id(), "FROZEN", "RULE_C", "the same"));
        send(frozen.id(), alert(UUID.randomUUID(), closed.id(), "FROZEN", "RULE_D", "closed"));
        afterSentinel(frozen.id(), sentinel);

        assertThat(statusOf(frozen)).isEqualTo(WalletStatus.FROZEN);
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(frozen.id()))
                .extracting(change -> change.reason())
                .containsExactly("RULE_A: first");
        assertThat(statusOf(closed)).isEqualTo(WalletStatus.CLOSED);
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(closed.id()))
                .extracting(change -> change.changedByRole())
                .containsExactly(ChangedBy.CUSTOMER);
    }

    @Test
    @DisplayName(
            "W13: a detail outside the contract records only the rule; a rule outside it is recorded as UNKNOWN_RULE")
    void invalidRuleOrDetailStillRestricts() throws Exception {
        var cases = new String[][] {
            {"TRANSFER_RATE", "x".repeat(121), "TRANSFER_RATE"},
            {"TRANSFER_RATE", "line\nbreak", "TRANSFER_RATE"},
            {"TRANSFER_RATE", "", "TRANSFER_RATE"},
            {"TRANSFER_RATE", null, "TRANSFER_RATE"},
            {"transfer rate", "11 transfers in 60 s", "UNKNOWN_RULE: 11 transfers in 60 s"},
            {"A".repeat(51), null, "UNKNOWN_RULE"},
            {null, "11 transfers in 60 s", "UNKNOWN_RULE: 11 transfers in 60 s"},
            {"TRANSFER_RATE", "ñ".repeat(120), "TRANSFER_RATE: " + "ñ".repeat(120)}
        };
        for (var c : cases) {
            var wallet = ars(register());
            send(wallet.id(), alert(UUID.randomUUID(), wallet.id(), "DEBIT_BLOCKED", c[0], c[1]));
            awaitStatus(wallet, WalletStatus.DEBIT_BLOCKED);
            assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(wallet.id()))
                    .extracting(change -> change.reason())
                    .containsExactly(c[2]);
        }
    }

    @Test
    @DisplayName("E2: a repeated alert changes nothing, even after an administrator lifted the restriction")
    void repeatedAlertIsIgnored() throws Exception {
        var wallet = ars(register());
        var sentinel = ars(register());
        var eventId = UUID.randomUUID();
        var message = alert(eventId, wallet.id(), "FROZEN", "TRANSFER_RATE", "11 transfers in 60 s");
        send(wallet.id(), message);
        awaitStatus(wallet, WalletStatus.FROZEN);
        var adminId = users.findByEmail("admin@example.com").orElseThrow().id();
        statusChanges.setByAdmin(adminId, wallet.id(), WalletStatus.ACTIVE, "False positive");

        send(wallet.id(), message);
        afterSentinel(wallet.id(), sentinel);

        assertThat(statusOf(wallet)).isEqualTo(WalletStatus.ACTIVE);
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(wallet.id())).hasSize(2);
    }

    @Test
    @DisplayName("E6: an alert that cannot be applied is logged with its event id and discarded, and changes nothing")
    void invalidAlertsAreDiscarded(CapturedOutput output) throws Exception {
        var wallet = ars(register());
        var sentinel = ars(register());
        var systemWallet = systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS);
        var unknownWallet = UUID.randomUUID();
        var unknownWalletEvent = UUID.randomUUID();
        var unknownVersion = UUID.randomUUID();

        send(wallet.id(), "not json");
        send(wallet.id(), null);
        send(wallet.id(), "[1, 2]");
        send(
                wallet.id(),
                alert(unknownVersion, wallet.id(), "FROZEN", "R", "d").replace("\"version\":1", "\"version\":2"));
        send(
                wallet.id(),
                alert(UUID.randomUUID(), wallet.id(), "FROZEN", "R", "d").replace("FraudAlertTriggered", "X"));
        send(wallet.id(), alert(null, wallet.id(), "FROZEN", "R", "d"));
        send(wallet.id(), alert(UUID.randomUUID(), wallet.id(), "ACTIVE", "R", "d"));
        send(wallet.id(), alert(UUID.randomUUID(), wallet.id(), "CLOSED", "R", "d"));
        send(wallet.id(), alert(UUID.randomUUID(), wallet.id(), "frozen", "R", "d"));
        send(wallet.id(), alert(UUID.randomUUID(), wallet.id(), null, "R", "d"));
        send(wallet.id(), alert(UUID.randomUUID(), null, "FROZEN", "R", "d"));
        send(
                wallet.id(),
                alert(UUID.randomUUID(), wallet.id(), "FROZEN", "R", "d")
                        .replace(wallet.id().toString(), "1-1-1-1-1"));
        var walletAsString = "\"" + wallet.id() + "\"";
        for (var notAString : new String[] {"{}", "[]", "123", "true"}) {
            send(
                    wallet.id(),
                    alert(UUID.randomUUID(), wallet.id(), "FROZEN", "R", "d").replace(walletAsString, notAString));
            send(
                    wallet.id(),
                    alert(UUID.randomUUID(), wallet.id(), "FROZEN", "R", "d").replace("\"FROZEN\"", notAString));
        }
        send(
                wallet.id(),
                alert(UUID.randomUUID(), wallet.id(), "FROZEN", "R", "d").replace("\"FraudAlertTriggered\"", "{}"));
        send(wallet.id(), alert(UUID.randomUUID(), systemWallet, "FROZEN", "R", "d"));
        send(wallet.id(), alert(unknownWalletEvent, unknownWallet, "FROZEN", "R", "d"));
        afterSentinel(wallet.id(), sentinel);

        assertThat(statusOf(wallet)).isEqualTo(WalletStatus.ACTIVE);
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(wallet.id())).isEmpty();
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(systemWallet)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "select count(*) from processed_events where event_id = ?", Long.class, unknownWalletEvent))
                .isZero();
        assertThat(output.getOut())
                .contains("Fraud alert " + unknownVersion + " discarded: unknown version")
                .contains("Fraud alert " + unknownWalletEvent + " discarded: wallet " + unknownWallet)
                .contains("Fraud alert discarded: no valid eventId")
                .contains("Fraud alert discarded: not a JSON object");
    }

    @Test
    @DisplayName("E4: an alert that cannot be processed yet is retried until it is applied, never skipped")
    void alertIsRetried() throws Exception {
        var wallet = ars(register());
        try (var connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (var lock = connection.prepareStatement("select id from wallets where id = ? for update")) {
                lock.setObject(1, wallet.id());
                lock.executeQuery();
            }
            send(wallet.id(), alert(UUID.randomUUID(), wallet.id(), "FROZEN", "TRANSFER_RATE", "retried"));
            // Longer than the lock timeout, so the first attempt fails.
            Thread.sleep(6_000);
            assertThat(statusOf(wallet)).isEqualTo(WalletStatus.ACTIVE);
            connection.rollback();
        }
        awaitStatus(wallet, WalletStatus.FROZEN);
    }

    /** Alerts with the same key share a partition, so once the sentinel is applied the earlier ones were too. */
    private void afterSentinel(UUID key, Wallet sentinel) throws Exception {
        send(key, alert(UUID.randomUUID(), sentinel.id(), "DEBIT_BLOCKED", "SENTINEL", "after the others"));
        awaitStatus(sentinel, WalletStatus.DEBIT_BLOCKED);
    }

    private String alert(UUID eventId, UUID walletId, String requestedStatus, String rule, String detail) {
        var payload = json.createObjectNode();
        payload.put("walletId", walletId == null ? null : walletId.toString());
        payload.put("requestedStatus", requestedStatus);
        payload.put("rule", rule);
        if (detail != null) {
            payload.put("detail", detail);
        }
        payload.put("unknownField", "ignored");
        var envelope = json.createObjectNode();
        envelope.put("eventId", eventId == null ? null : eventId.toString());
        envelope.put("type", "FraudAlertTriggered");
        envelope.put("version", 1);
        envelope.put("occurredAt", "2026-11-20T15:04:05Z");
        envelope.set("payload", payload);
        return json.writeValueAsString(envelope);
    }

    private void send(UUID key, String message) throws Exception {
        kafka.send(KafkaTopics.FRAUD_ALERTS, key.toString(), message).get();
    }

    private void awaitStatus(Wallet wallet, WalletStatus expected) {
        await().atMost(WAIT).until(() -> statusOf(wallet) == expected);
    }

    private WalletStatus statusOf(Wallet wallet) {
        return WalletStatus.valueOf(
                jdbc.queryForObject("select status from wallets where id = ?", String.class, wallet.id()));
    }

    private Registration register() {
        return registrationService.registerCustomer("alert-" + UUID.randomUUID() + "@example.com", "secret-pass");
    }

    private static Wallet ars(Registration registration) {
        return wallet(registration, Currency.ARS);
    }

    private static Wallet usd(Registration registration) {
        return wallet(registration, Currency.USD);
    }

    private static Wallet wallet(Registration registration, Currency currency) {
        return registration.wallets().stream()
                .filter(w -> w.currency() == currency)
                .findFirst()
                .orElseThrow();
    }
}
