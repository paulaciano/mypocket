package com.amillioncodelines.mypocket.walletcore.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.user.application.LoginService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService.Registration;
import com.amillioncodelines.mypocket.walletcore.user.infrastructure.UserRepository;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.ChangedBy;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletStatusChangeRepository;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class AdminWalletStatusTest {

    private static final String ADMIN_EMAIL = "admin@example.com";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    RegistrationService registrationService;

    @Autowired
    LoginService loginService;

    @Autowired
    UserRepository users;

    @Autowired
    SystemWallets systemWallets;

    @Autowired
    WalletStatusChangeRepository changes;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName(
            "W5, W7, W13: an administrator moves a wallet between statuses in any direction, and each change is recorded")
    void adminChangesStatusInAnyDirection() throws Exception {
        var ana = register();
        var wallet = ars(ana);

        setStatus(wallet.id(), "FROZEN", "Chargeback under investigation")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(wallet.id().toString()))
                .andExpect(jsonPath("$.accountNumber").value(wallet.accountNumber()))
                .andExpect(jsonPath("$.ownerId").value(ana.user().id().toString()))
                .andExpect(jsonPath("$.currency").value("ARS"))
                .andExpect(jsonPath("$.status").value("FROZEN"))
                .andExpect(jsonPath("$.balance").value("0.00"))
                .andExpect(jsonPath("$.createdAt").exists())
                .andExpect(jsonPath("$.reason").doesNotExist());
        setStatus(wallet.id(), "DEBIT_BLOCKED", "Partially cleared").andExpect(status().isOk());
        setStatus(wallet.id(), "ACTIVE", "Cleared").andExpect(status().isOk());

        assertThat(statusOf(wallet.id())).isEqualTo("ACTIVE");
        var adminId = users.findByEmail(ADMIN_EMAIL).orElseThrow().id();
        var history = changes.findByWalletIdOrderByCreatedAtAscIdAsc(wallet.id());
        assertThat(history)
                .extracting(change -> change.previousStatus(), change -> change.newStatus(), change -> change.reason())
                .containsExactly(
                        tuple(WalletStatus.ACTIVE, WalletStatus.FROZEN, "Chargeback under investigation"),
                        tuple(WalletStatus.FROZEN, WalletStatus.DEBIT_BLOCKED, "Partially cleared"),
                        tuple(WalletStatus.DEBIT_BLOCKED, WalletStatus.ACTIVE, "Cleared"));
        assertThat(history).allSatisfy(change -> {
            assertThat(change.changedByRole()).isEqualTo(ChangedBy.ADMIN);
            assertThat(change.changedBy()).isEqualTo(adminId);
            assertThat(change.createdAt()).isNotNull();
        });
    }

    @Test
    @DisplayName("W5, W13: setting the status a wallet already has changes nothing and is not recorded")
    void sameStatusIsNotAChange() throws Exception {
        var wallet = ars(register());

        setStatus(wallet.id(), "ACTIVE", "Nothing to do")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(wallet.id())).isEmpty();
    }

    @Test
    @DisplayName("W9: a closed wallet cannot change status")
    void closedWalletIsFinal() throws Exception {
        var wallet = ars(register());
        jdbc.update("update wallets set status = 'CLOSED' where id = ?", wallet.id());

        setStatus(wallet.id(), "ACTIVE", "Reopen")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WALLET_CLOSED"));

        assertThat(statusOf(wallet.id())).isEqualTo("CLOSED");
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(wallet.id())).isEmpty();
    }

    @Test
    @DisplayName("W5: system wallets and unknown wallets are not found")
    void onlyCustomerWallets() throws Exception {
        setStatus(systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS), "FROZEN", "No")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
        setStatus(UUID.randomUUID(), "FROZEN", "No")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
    }

    @Test
    @DisplayName("W5: the status must be ACTIVE, DEBIT_BLOCKED or FROZEN and the reason 1 to 200 characters")
    void validatesRequest() throws Exception {
        var wallet = ars(register());

        setStatus(wallet.id(), "CLOSED", "Close it")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("status"));
        setStatus(wallet.id(), "SUSPENDED", "Unknown")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("status"));
        for (var reason : new String[] {"", "   ", "x".repeat(201)}) {
            setStatus(wallet.id(), "FROZEN", reason)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors[0].field").value("reason"));
        }
        mockMvc.perform(put("/api/v1/admin/wallets/{id}/status", wallet.id())
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"FROZEN\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
        setStatus(wallet.id(), "FROZEN", "x".repeat(200)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("W7: a customer cannot change the status of a wallet, not even their own")
    void customersCannotChangeStatus() throws Exception {
        var ana = register();
        mockMvc.perform(put("/api/v1/admin/wallets/{id}/status", ars(ana).id())
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("ACTIVE", "Mine")))
                .andExpect(status().isForbidden());
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(ars(ana).id()))
                .isEmpty();
    }

    @Test
    @DisplayName("W14: the customer sees the status but never the reason, and the reason is not logged")
    void reasonIsInternal(CapturedOutput output) throws Exception {
        var ana = register();
        var reason = "Internal-" + UUID.randomUUID();
        setStatus(ars(ana).id(), "DEBIT_BLOCKED", reason).andExpect(status().isOk());

        var body = mockMvc.perform(
                        get("/api/v1/wallets/{id}", ars(ana).id()).header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DEBIT_BLOCKED"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(body).doesNotContain(reason);
        assertThat(output.getAll()).doesNotContain(reason);
    }

    @Test
    @DisplayName("W13: status changes are append-only, also for anyone writing to the database directly")
    void historyIsAppendOnly() throws Exception {
        var wallet = ars(register());
        setStatus(wallet.id(), "FROZEN", "Audit").andExpect(status().isOk());

        assertThatThrownBy(() ->
                        jdbc.update("update wallet_status_changes set reason = 'x' where wallet_id = ?", wallet.id()))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("delete from wallet_status_changes where wallet_id = ?", wallet.id()))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.execute("truncate wallet_status_changes")).hasMessageContaining("append-only");
    }

    @Test
    @DisplayName(
            "W14: a reason with control or invisible formatting characters is a bad request, also for a replacement")
    void reasonWithControlCharactersIsRejected() throws Exception {
        var ana = register();
        var wallet = ars(ana);
        for (var reason : new String[] {"bad\\u0000reason", "\\u200b", "line\\u2028break"}) {
            setStatus(wallet.id(), "FROZEN", reason)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.errors[0].field").value("reason"));
        }
        assertThat(statusOf(wallet.id())).isEqualTo("ACTIVE");

        jdbc.update("update wallets set status = 'CLOSED' where id = ?", wallet.id());
        mockMvc.perform(post("/api/v1/admin/wallets/{id}/replacement", wallet.id())
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"reason": "bad\\u0000reason"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("reason"));
    }

    private ResultActions setStatus(UUID walletId, String status, String reason) throws Exception {
        return mockMvc.perform(put("/api/v1/admin/wallets/{id}/status", walletId)
                .header(HttpHeaders.AUTHORIZATION, adminBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(status, reason)));
    }

    private static String body(String status, String reason) {
        return """
                {"status": "%s", "reason": "%s"}
                """.formatted(status, reason);
    }

    private String statusOf(UUID walletId) {
        return jdbc.queryForObject("select status from wallets where id = ?", String.class, walletId);
    }

    private String adminBearer() {
        return "Bearer " + loginService.login(ADMIN_EMAIL, "admin-test-example").value();
    }

    private String bearer(Registration registration) {
        return "Bearer "
                + loginService.login(registration.user().email(), "secret-pass").value();
    }

    private Registration register() {
        return registrationService.registerCustomer("status-" + UUID.randomUUID() + "@example.com", "secret-pass");
    }

    private static Wallet ars(Registration registration) {
        return registration.wallets().stream()
                .filter(wallet -> wallet.currency() == Currency.ARS)
                .findFirst()
                .orElseThrow();
    }
}
