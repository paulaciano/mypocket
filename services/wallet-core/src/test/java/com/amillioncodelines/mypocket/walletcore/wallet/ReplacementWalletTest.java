package com.amillioncodelines.mypocket.walletcore.wallet;

import static com.amillioncodelines.mypocket.walletcore.ProviderWebhook.signed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class ReplacementWalletTest {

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
            "W12, W13: a closed wallet gets a replacement with a new id and account number, recorded with its reason")
    void opensReplacement() throws Exception {
        var ana = register();
        var closed = ars(ana);
        closeDirectly(closed.id());

        var body = replace(closed.id(), "Customer asked to use ARS again")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value(ana.user().id().toString()))
                .andExpect(jsonPath("$.currency").value("ARS"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.balance").value("0.00"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        var replacementId = UUID.fromString(JsonPath.read(body, "$.id"));
        String replacementNumber = JsonPath.read(body, "$.accountNumber");

        assertThat(replacementId).isNotEqualTo(closed.id());
        assertThat(replacementNumber).isNotEqualTo(closed.accountNumber());
        assertThat(statusOf(closed.id())).isEqualTo("CLOSED");
        mockMvc.perform(get("/api/v1/wallets").header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(replacementId.toString()))
                .andExpect(jsonPath("$[0].accountNumber").value(replacementNumber));
        var adminId = users.findByEmail(ADMIN_EMAIL).orElseThrow().id();
        assertThat(changes.findByWalletIdOrderByCreatedAtAscIdAsc(replacementId))
                .singleElement()
                .satisfies(change -> {
                    assertThat(change.previousStatus()).isNull();
                    assertThat(change.newStatus()).isEqualTo(WalletStatus.ACTIVE);
                    assertThat(change.reason()).isEqualTo("Customer asked to use ARS again");
                    assertThat(change.changedByRole()).isEqualTo(ChangedBy.ADMIN);
                    assertThat(change.changedBy()).isEqualTo(adminId);
                });
    }

    @Test
    @DisplayName(
            "W12: the closed wallet's account number still names the closed wallet, so its money never reaches the replacement")
    void oldAccountNumberDoesNotReachReplacement() throws Exception {
        var ana = register();
        var closed = ars(ana);
        closeDirectly(closed.id());
        var replacementId = UUID.fromString(JsonPath.read(
                replace(closed.id(), "Reopen ARS").andReturn().getResponse().getContentAsString(), "$.id"));

        mockMvc.perform(signed(
                        "/api/v1/webhooks/cash-ins", """
                        {"reference": "%s", "accountNumber": "%s", "currency": "ARS", "amount": "5.00"}
                        """.formatted("CI-" + UUID.randomUUID(), closed.accountNumber())))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("WALLET_CANNOT_RECEIVE"));

        assertThat(jdbc.queryForObject("select balance from wallets where id = ?", BigDecimal.class, replacementId))
                .isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("W12: only a closed wallet can be replaced")
    void onlyClosedWallets() throws Exception {
        var ana = register();
        for (var status : new String[] {"ACTIVE", "DEBIT_BLOCKED", "FROZEN"}) {
            jdbc.update("update wallets set status = ? where id = ?", status, ars(ana).id());
            replace(ars(ana).id(), "Not closed")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("WALLET_NOT_CLOSED"));
        }
        assertThat(walletsOf(ana)).isEqualTo(2);
    }

    @Test
    @DisplayName("W1, W12: a customer who already has an open wallet in the currency gets no second one")
    void oneOpenWalletPerCurrency() throws Exception {
        var ana = register();
        closeDirectly(ars(ana).id());
        replace(ars(ana).id(), "First").andExpect(status().isCreated());

        replace(ars(ana).id(), "Second")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WALLET_ALREADY_OPEN"));
        assertThat(walletsOf(ana)).isEqualTo(3);
    }

    @Test
    @DisplayName("W1, W12: replacements requested at the same time open a single wallet")
    void concurrentReplacementsOpenOneWallet() throws Exception {
        var ana = register();
        closeDirectly(ars(ana).id());
        // A second closed ARS wallet: replacing both at once can only be stopped by the database.
        var otherClosed = UUID.randomUUID();
        jdbc.update(
                """
                insert into wallets (id, kind, account_number, owner_id, currency, status, balance, created_at)
                values (?, 'CUSTOMER', ?, ?, 'ARS', 'CLOSED', 0, now())""",
                otherClosed,
                String.valueOf(9_000_000_000L + (long) (Math.random() * 999_999_999L)),
                ana.user().id());
        var token = adminBearer();
        var targets = new UUID[] {ars(ana).id(), ars(ana).id(), otherClosed, otherClosed, ars(ana).id(), otherClosed};
        var start = new CountDownLatch(1);
        var statuses = new ArrayList<Integer>();
        try (var executor = Executors.newFixedThreadPool(targets.length)) {
            var results = new ArrayList<Future<Integer>>();
            for (var target : targets) {
                results.add(executor.submit(() -> {
                    start.await();
                    return mockMvc.perform(post("/api/v1/admin/wallets/{id}/replacement", target)
                                    .header(HttpHeaders.AUTHORIZATION, token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"reason\": \"Race\"}"))
                            .andReturn()
                            .getResponse()
                            .getStatus();
                }));
            }
            start.countDown();
            for (var result : results) {
                statuses.add(result.get());
            }
        }

        assertThat(statuses).containsOnly(201, 409).filteredOn(s -> s == 201).hasSize(1);
        assertThat(jdbc.queryForObject(
                        "select count(*) from wallets where owner_id = ? and currency = 'ARS' and status <> 'CLOSED'",
                        Long.class,
                        ana.user().id()))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("W1: the database itself refuses a second open wallet in the same currency")
    void databaseRefusesSecondOpenWallet() {
        var ana = register();
        assertThatThrownBy(() -> jdbc.update("""
                        insert into wallets (id, kind, account_number, owner_id, currency, status, balance, created_at)
                        values (?, 'CUSTOMER', '9999999990', ?, 'ARS', 'ACTIVE', 0, now())""", UUID.randomUUID(), ana.user().id()))
                .hasMessageContaining("uk_wallets_owner_currency_open");
    }

    @Test
    @DisplayName("W12: system and unknown wallets are not found; the reason is required, up to 200 characters")
    void validatesRequest() throws Exception {
        replace(systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS), "No")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
        replace(UUID.randomUUID(), "No").andExpect(status().isNotFound());
        var ana = register();
        closeDirectly(ars(ana).id());
        for (var reason : new String[] {"", "  ", "x".repeat(201)}) {
            replace(ars(ana).id(), reason)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors[0].field").value("reason"));
        }
        assertThat(walletsOf(ana)).isEqualTo(2);
    }

    @Test
    @DisplayName("W12: a customer cannot open a replacement, not even for their own wallet")
    void customersCannotReplace() throws Exception {
        var ana = register();
        closeDirectly(ars(ana).id());
        mockMvc.perform(post("/api/v1/admin/wallets/{id}/replacement", ars(ana).id())
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Mine\"}"))
                .andExpect(status().isForbidden());
        assertThat(walletsOf(ana)).isEqualTo(2);
    }

    private ResultActions replace(UUID walletId, String reason) throws Exception {
        return mockMvc.perform(post("/api/v1/admin/wallets/{id}/replacement", walletId)
                .header(HttpHeaders.AUTHORIZATION, adminBearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\": \"%s\"}".formatted(reason)));
    }

    // Closing through the API comes with its own rules (W8); here only the resulting status matters.
    private void closeDirectly(UUID walletId) {
        jdbc.update("update wallets set status = 'CLOSED' where id = ?", walletId);
    }

    private String statusOf(UUID walletId) {
        return jdbc.queryForObject("select status from wallets where id = ?", String.class, walletId);
    }

    private long walletsOf(Registration registration) {
        return jdbc.queryForObject(
                "select count(*) from wallets where owner_id = ?",
                Long.class,
                registration.user().id());
    }

    private String adminBearer() {
        return "Bearer " + loginService.login(ADMIN_EMAIL, "admin-test-example").value();
    }

    private String bearer(Registration registration) {
        return "Bearer "
                + loginService.login(registration.user().email(), "secret-pass").value();
    }

    private Registration register() {
        return registrationService.registerCustomer("replace-" + UUID.randomUUID() + "@example.com", "secret-pass");
    }

    private static Wallet ars(Registration registration) {
        return registration.wallets().stream()
                .filter(wallet -> wallet.currency() == Currency.ARS)
                .findFirst()
                .orElseThrow();
    }
}
