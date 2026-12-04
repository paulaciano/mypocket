package com.amillioncodelines.mypocket.walletcore.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.FakePayoutProvider;
import com.amillioncodelines.mypocket.walletcore.ManualPayoutTimer;
import com.amillioncodelines.mypocket.walletcore.TestcontainersConfiguration;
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
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Kafka's host name does not resolve, as when its container is stopped in the Docker network. */
@SpringBootTest(properties = "spring.kafka.bootstrap-servers=no-such-host.invalid:9092")
@AutoConfigureMockMvc
@ActiveProfiles("test")
// Closed afterwards, so its relay stops retrying in the background of the other tests.
@DirtiesContext
class KafkaUnresolvableTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class PostgresOnly {

        @Bean
        @ServiceConnection
        PostgreSQLContainer postgres() {
            return new PostgreSQLContainer(TestcontainersConfiguration.POSTGRES_IMAGE);
        }

        @Bean
        @Primary
        FakePayoutProvider fakePayoutProvider() {
            return new FakePayoutProvider();
        }

        @Bean
        @Primary
        ManualPayoutTimer manualPayoutTimer() {
            return new ManualPayoutTimer();
        }
    }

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

    @Test
    @DisplayName("E5: wallet-core starts and transfers go on when Kafka's host name does not resolve")
    void startsWithoutKafka() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");

        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana))
                        .header("Idempotency-Key", "key-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceWalletId": "%s", "destinationAccountNumber": "%s", "amount": "1.00"}
                                """.formatted(ars(ana).id(), ars(bruno).accountNumber())))
                .andExpect(status().isCreated());

        assertThat(jdbc.queryForObject(
                        "select count(*) from outbox_events where aggregate_key = ? and published_at is null",
                        Long.class,
                        ars(ana).id()))
                .isEqualTo(1);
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
        return registrationService.registerCustomer("nokafka-" + UUID.randomUUID() + "@example.com", "secret-pass");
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
