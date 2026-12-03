package com.amillioncodelines.mypocket.walletcore.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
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
import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@IntegrationTest
class TransferOutboxTest {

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
    JsonMapper json;

    @Test
    @DisplayName("E1: a completed transfer writes one TransferCompleted event, keyed by the sender wallet")
    void transferWritesItsEvent() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");
        var key = "key-" + UUID.randomUUID();

        var body = transfer(ana, ars(bruno), "2.50", key)
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String transferId = JsonPath.read(body, "$.id");
        String createdAt = JsonPath.read(body, "$.createdAt");

        var events = eventsOf(ars(ana));
        assertThat(events).hasSize(1);
        var event = events.getFirst();
        assertThat(event.get("type")).isEqualTo("TransferCompleted");
        assertThat(event.get("published_at")).isNull();
        assertThat(((Timestamp) event.get("created_at")).toInstant()).isEqualTo(Instant.parse(createdAt));
        assertThat(json.readTree((String) event.get("payload"))).isEqualTo(json.readTree("""
                        {"transferId": "%s", "sourceWalletId": "%s", "destinationWalletId": "%s",
                         "currency": "ARS", "amount": "2.50"}
                        """.formatted(
                        transferId, ars(ana).id(), ars(bruno).id())));

        transfer(ana, ars(bruno), "2.50", key).andExpect(status().isCreated());
        assertThat(eventsOf(ars(ana)))
                .as("an idempotent replay writes no event")
                .hasSize(1);
    }

    @Test
    @DisplayName("E1: a rejected transfer writes no event")
    void rejectedTransferWritesNoEvent() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "1.00");

        transfer(ana, ars(bruno), "5.00", "key-" + UUID.randomUUID()).andExpect(status().isUnprocessableContent());

        assertThat(eventsOf(ars(ana))).isEmpty();
    }

    private ResultActions transfer(Registration from, Wallet to, String amount, String key) throws Exception {
        return mockMvc.perform(post("/api/v1/transfers")
                .header(HttpHeaders.AUTHORIZATION, bearer(from))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"sourceWalletId": "%s", "destinationAccountNumber": "%s", "amount": "%s"}
                        """.formatted(ars(from).id(), to.accountNumber(), amount)));
    }

    private List<Map<String, Object>> eventsOf(Wallet wallet) {
        return jdbc.queryForList("select * from outbox_events where aggregate_key = ?", wallet.id());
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
        return registrationService.registerCustomer("outbox-" + UUID.randomUUID() + "@example.com", "secret-pass");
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
