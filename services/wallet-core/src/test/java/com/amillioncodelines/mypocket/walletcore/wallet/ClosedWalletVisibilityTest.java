package com.amillioncodelines.mypocket.walletcore.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class ClosedWalletVisibilityTest {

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
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("W10: a customer's closed wallet is not listed and answers as if it did not exist")
    void closedWalletIsNotSeen() throws Exception {
        var ana = register();
        close(ars(ana));

        mockMvc.perform(get("/api/v1/wallets").header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(usd(ana).id().toString()));
        mockMvc.perform(get("/api/v1/wallets/{id}", ars(ana).id()).header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/wallets/{id}/entries", ars(ana).id())
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
    }

    @Test
    @DisplayName(
            "W10: a closed wallet cannot be operated: transfers and withdrawals from it answer as if it did not exist")
    void closedWalletCannotBeOperated() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");
        close(ars(ana));

        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana))
                        .header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceWalletId": "%s", "destinationAccountNumber": "%s", "amount": "1.00"}
                                """.formatted(ars(ana).id(), ars(bruno).accountNumber())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
        mockMvc.perform(withdrawal(ana, ars(ana)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));

        assertThat(balance(ars(ana))).isEqualByComparingTo("10.00");
        assertThat(balance(ars(bruno))).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("W10: transfers and withdrawals are seen only through a wallet that is still open")
    void movementsAreSeenThroughOpenWalletsOnly() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");
        var transfer = mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana))
                        .header("Idempotency-Key", newKey())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceWalletId": "%s", "destinationAccountNumber": "%s", "amount": "2.00"}
                                """.formatted(ars(ana).id(), ars(bruno).accountNumber())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String transferId = JsonPath.read(transfer, "$.id");
        var withdrawal = mockMvc.perform(withdrawal(ana, ars(ana)))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String withdrawalId = JsonPath.read(withdrawal, "$.id");

        close(ars(ana));

        mockMvc.perform(get("/api/v1/transfers/{id}", transferId).header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("TRANSFER_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/transfers/{id}", transferId).header(HttpHeaders.AUTHORIZATION, bearer(bruno)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/withdrawals/{id}", withdrawalId).header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_NOT_FOUND"));
    }

    private RequestBuilder withdrawal(Registration user, Wallet wallet) {
        return post("/api/v1/wallets/{id}/withdrawals", wallet.id())
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"amount": "1.00", "destination": "CBU 0170099220000067797370"}
                        """);
    }

    // Closing through the API comes with its own rules (W8); here only the resulting status matters.
    private void close(Wallet wallet) {
        jdbc.update("update wallets set status = 'CLOSED' where id = ?", wallet.id());
    }

    private void fund(Wallet wallet, String amount) {
        tx.executeWithoutResult(status -> ledger.move(
                TransactionType.CASH_IN,
                Money.of(amount, wallet.currency()),
                null,
                systemWallets.id(SystemPurpose.EXTERNAL, wallet.currency()),
                wallet.id()));
    }

    private BigDecimal balance(Wallet wallet) {
        return wallets.findById(wallet.id()).orElseThrow().balance();
    }

    private Registration register() {
        return registrationService.registerCustomer("closed-" + UUID.randomUUID() + "@example.com", "secret-pass");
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

    private static String newKey() {
        return "key-" + UUID.randomUUID();
    }
}
