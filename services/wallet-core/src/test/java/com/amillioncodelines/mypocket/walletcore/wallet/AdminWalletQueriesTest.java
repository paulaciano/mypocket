package com.amillioncodelines.mypocket.walletcore.wallet;

import static com.amillioncodelines.mypocket.walletcore.ProviderWebhook.signed;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.user.application.LoginService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService.Registration;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class AdminWalletQueriesTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    RegistrationService registrationService;

    @Autowired
    LoginService loginService;

    @Autowired
    SystemWallets systemWallets;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName(
            "W11: an administrator lists a customer's wallets, closed ones included: open first, then closed, newest first")
    void listsByOwnerWithClosedOnes() throws Exception {
        var ana = register();
        var firstArs = ars(ana).id();
        closeDirectly(firstArs);
        var secondArs = replacement(firstArs);
        closeDirectly(secondArs);
        var thirdArs = replacement(secondArs);

        find("ownerId", ana.user().id().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].id").value(thirdArs.toString()))
                .andExpect(jsonPath("$[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$[1].id").value(usd(ana).id().toString()))
                .andExpect(jsonPath("$[2].id").value(secondArs.toString()))
                .andExpect(jsonPath("$[2].status").value("CLOSED"))
                .andExpect(jsonPath("$[3].id").value(firstArs.toString()))
                .andExpect(jsonPath("$[3].ownerId").value(ana.user().id().toString()));
    }

    @Test
    @DisplayName("W11: an administrator finds a closed wallet by its account number; an unknown number finds nothing")
    void findsByAccountNumber() throws Exception {
        var ana = register();
        closeDirectly(ars(ana).id());

        find("accountNumber", ars(ana).accountNumber())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(ars(ana).id().toString()))
                .andExpect(jsonPath("$[0].ownerId").value(ana.user().id().toString()))
                .andExpect(jsonPath("$[0].status").value("CLOSED"));
        find("ownerId", UUID.randomUUID().toString())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/v1/admin/wallets")
                        .param("accountNumber", unusedAccountNumber())
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("W11: the search takes exactly one of ownerId and accountNumber, and a well-formed account number")
    void searchParametersAreValidated() throws Exception {
        var ana = register();
        mockMvc.perform(get("/api/v1/admin/wallets").header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("accountNumber"))
                .andExpect(jsonPath("$.errors[1].field").value("ownerId"));
        mockMvc.perform(get("/api/v1/admin/wallets")
                        .param("ownerId", ana.user().id().toString())
                        .param("accountNumber", ars(ana).accountNumber())
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        find("accountNumber", "12345")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("accountNumber"));
        find("ownerId", "not-a-uuid")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    @Test
    @DisplayName("W11, L6: an administrator sees the history of a closed wallet")
    void historyOfClosedWallet() throws Exception {
        var ana = register();
        mockMvc.perform(signed("/api/v1/webhooks/cash-ins", """
                        {"reference": "%s", "accountNumber": "%s", "currency": "ARS", "amount": "5.00"}
                        """.formatted(
                                "CI-" + UUID.randomUUID(), ars(ana).accountNumber())))
                .andExpect(status().isCreated());
        closeDirectly(ars(ana).id());

        mockMvc.perform(get("/api/v1/admin/wallets/{id}/entries", ars(ana).id())
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].type").value("CASH_IN"))
                .andExpect(jsonPath("$.content[0].direction").value("CREDIT"))
                .andExpect(jsonPath("$.content[0].amount").value("5.00"));
    }

    @Test
    @DisplayName("W11: the administrator history answers 404 for a system wallet or an unknown one")
    void historyOfSystemOrUnknownWallet() throws Exception {
        var external = systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS);
        for (var walletId : new UUID[] {external, UUID.randomUUID()}) {
            mockMvc.perform(get("/api/v1/admin/wallets/{id}/entries", walletId)
                            .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("W11: a customer cannot use the administrator queries, not even for their own wallets")
    void customersCannotQueryAsAdmin() throws Exception {
        var ana = register();
        mockMvc.perform(get("/api/v1/admin/wallets")
                        .param("ownerId", ana.user().id().toString())
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/wallets/{id}/entries", ars(ana).id())
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("L6: a page beyond 1,000,000 is a bad request, in the customer and the administrator history")
    void pageBeyondTheLimitIsRejected() throws Exception {
        var ana = register();
        mockMvc.perform(get("/api/v1/admin/wallets/{id}/entries", ars(ana).id())
                        .param("page", "2147483647")
                        .header(HttpHeaders.AUTHORIZATION, adminBearer()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/wallets/{id}/entries", ars(ana).id())
                        .param("page", "1000001")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mockMvc.perform(get("/api/v1/wallets/{id}/entries", ars(ana).id())
                        .param("page", "1000000")
                        .param("size", "100")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(0));
    }

    @Test
    @DisplayName("W12: a replacement's createdAt is the same in its creation response and in later queries")
    void replacementCreatedAtIsStable() throws Exception {
        var ana = register();
        closeDirectly(ars(ana).id());
        var created = mockMvc.perform(post("/api/v1/admin/wallets/{id}/replacement", ars(ana).id())
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Customer asked for it\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String createdAt = JsonPath.read(created, "$.createdAt");

        find("accountNumber", JsonPath.read(created, "$.accountNumber"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].createdAt").value(createdAt));
    }

    private ResultActions find(String parameter, String value) throws Exception {
        return mockMvc.perform(
                get("/api/v1/admin/wallets").param(parameter, value).header(HttpHeaders.AUTHORIZATION, adminBearer()));
    }

    private UUID replacement(UUID closedWalletId) throws Exception {
        var body = mockMvc.perform(post("/api/v1/admin/wallets/{id}/replacement", closedWalletId)
                        .header(HttpHeaders.AUTHORIZATION, adminBearer())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\": \"Customer asked for it\"}"))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private void closeDirectly(UUID walletId) {
        jdbc.update("update wallets set status = 'CLOSED' where id = ?", walletId);
    }

    private String unusedAccountNumber() {
        while (true) {
            var candidate =
                    "%010d".formatted(Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 10_000_000_000L));
            var used =
                    jdbc.queryForObject("select count(*) from wallets where account_number = ?", Long.class, candidate);
            if (used == 0) {
                return candidate;
            }
        }
    }

    private String adminBearer() {
        return "Bearer "
                + loginService.login("admin@example.com", "admin-test-example").value();
    }

    private String bearer(Registration registration) {
        return "Bearer "
                + loginService.login(registration.user().email(), "secret-pass").value();
    }

    private Registration register() {
        return registrationService.registerCustomer("queries-" + UUID.randomUUID() + "@example.com", "secret-pass");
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
