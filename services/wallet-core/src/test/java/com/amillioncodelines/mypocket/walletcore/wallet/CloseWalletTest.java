package com.amillioncodelines.mypocket.walletcore.wallet;

import static com.amillioncodelines.mypocket.walletcore.ProviderWebhook.signed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import com.amillioncodelines.mypocket.walletcore.wallet.domain.ChangedBy;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletStatusChangeRepository;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class CloseWalletTest {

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
    WalletRepository wallets;

    @Autowired
    WalletStatusChangeRepository changes;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName(
            "W8, W9, W13: an active wallet with no balance and no pending withdrawals is closed for good, and it is recorded")
    void closesWallet() throws Exception {
        var ana = register();

        close(ana, ars(ana)).andExpect(status().isNoContent());

        assertThat(statusOf(ars(ana))).isEqualTo(WalletStatus.CLOSED);
        var history = changes.findByWalletIdOrderByCreatedAtAscIdAsc(ars(ana).id());
        assertThat(history).singleElement().satisfies(change -> {
            assertThat(change.previousStatus()).isEqualTo(WalletStatus.ACTIVE);
            assertThat(change.newStatus()).isEqualTo(WalletStatus.CLOSED);
            assertThat(change.reason()).isNull();
            assertThat(change.changedByRole()).isEqualTo(ChangedBy.CUSTOMER);
            assertThat(change.changedBy()).isEqualTo(ana.user().id());
        });
        assertThat(statusOf(usd(ana))).isEqualTo(WalletStatus.ACTIVE);
    }

    @Test
    @DisplayName("W9: closing an already closed wallet changes nothing, so a retry is safe")
    void closingTwiceIsSafe() throws Exception {
        var ana = register();
        close(ana, ars(ana)).andExpect(status().isNoContent());

        close(ana, ars(ana)).andExpect(status().isNoContent());

        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(ars(ana).id()))
                .hasSize(1);
    }

    @Test
    @DisplayName("W8: only an active wallet can be closed")
    void onlyActiveWallets() throws Exception {
        for (var status : new String[] {"DEBIT_BLOCKED", "FROZEN"}) {
            var ana = register();
            jdbc.update("update wallets set status = ? where id = ?", status, ars(ana).id());

            close(ana, ars(ana))
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("WALLET_NOT_ACTIVE"));
            assertThat(statusOf(ars(ana)).name()).isEqualTo(status);
        }
    }

    @Test
    @DisplayName("W8: a wallet with money cannot be closed")
    void balanceMustBeZero() throws Exception {
        var ana = register();
        fund(ars(ana), "0.01");

        close(ana, ars(ana))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("BALANCE_NOT_ZERO"));
        assertThat(statusOf(ars(ana))).isEqualTo(WalletStatus.ACTIVE);
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(ars(ana).id()))
                .isEmpty();
    }

    @Test
    @DisplayName("W8, W4: a wallet with a pending withdrawal cannot be closed until it is settled")
    void pendingWithdrawalsBlockClosing() throws Exception {
        var ana = register();
        fund(ars(ana), "10.00");
        var response = mockMvc.perform(post("/api/v1/wallets/{id}/withdrawals", ars(ana).id())
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana))
                        .header("Idempotency-Key", "key-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": "10.00", "destination": "CBU 0170099220000067797370"}
                                """))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String withdrawalId = JsonPath.read(response, "$.id");

        close(ana, ars(ana))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PENDING_WITHDRAWALS"));

        mockMvc.perform(signed("/api/v1/webhooks/withdrawals/" + withdrawalId + "/settlement", """
                        {"withdrawalId": "%s", "outcome": "COMPLETED", "reference": "PRV-%s"}
                        """.formatted(
                                withdrawalId, UUID.randomUUID())))
                .andExpect(status().isOk());
        close(ana, ars(ana)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("W10: another customer's wallet, or an unknown one, is not found")
    void onlyOwnWallets() throws Exception {
        var ana = register();
        var bruno = register();

        close(bruno, ars(ana))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
        mockMvc.perform(post("/api/v1/wallets/{id}/close", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/wallets/{id}/close", systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS))
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isNotFound());
        assertThat(statusOf(ars(ana))).isEqualTo(WalletStatus.ACTIVE);
    }

    @Test
    @DisplayName("W8: a cash-in racing a close never leaves money in a closed wallet")
    void cashInRacingClose() throws Exception {
        for (int round = 0; round < 10; round++) {
            var ana = register();
            var wallet = ars(ana);
            var token = bearer(ana);
            var start = new CountDownLatch(1);
            try (var executor = Executors.newFixedThreadPool(2)) {
                var cashIn = executor.submit(() -> {
                    start.await();
                    return mockMvc.perform(signed("/api/v1/webhooks/cash-ins", """
                                    {"reference": "%s", "accountNumber": "%s", "currency": "ARS", "amount": "5.00"}
                                    """.formatted(
                                            "CI-" + UUID.randomUUID(), wallet.accountNumber())))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                });
                var closing = executor.submit(() -> {
                    start.await();
                    return mockMvc.perform(post("/api/v1/wallets/{id}/close", wallet.id())
                                    .header(HttpHeaders.AUTHORIZATION, token))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                });
                start.countDown();
                var cashInStatus = cashIn.get();
                var closeStatus = closing.get();

                var current = wallets.findById(wallet.id()).orElseThrow();
                if (current.status() == WalletStatus.CLOSED) {
                    assertThat(closeStatus).isEqualTo(204);
                    assertThat(cashInStatus).isEqualTo(422);
                    assertThat(current.balance()).isEqualByComparingTo("0.00");
                } else {
                    assertThat(closeStatus).isEqualTo(422);
                    assertThat(cashInStatus).isEqualTo(201);
                    assertThat(current.balance()).isEqualByComparingTo("5.00");
                }
            }
        }
    }

    private ResultActions close(Registration user, Wallet wallet) throws Exception {
        return mockMvc.perform(
                post("/api/v1/wallets/{id}/close", wallet.id()).header(HttpHeaders.AUTHORIZATION, bearer(user)));
    }

    private WalletStatus statusOf(Wallet wallet) {
        return wallets.findById(wallet.id()).orElseThrow().status();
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
        return registrationService.registerCustomer("close-" + UUID.randomUUID() + "@example.com", "secret-pass");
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

    private String bearer(Registration registration) {
        return "Bearer "
                + loginService.login(registration.user().email(), "secret-pass").value();
    }
}
