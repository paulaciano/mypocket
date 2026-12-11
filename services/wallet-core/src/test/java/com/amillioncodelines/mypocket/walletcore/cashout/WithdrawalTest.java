package com.amillioncodelines.mypocket.walletcore.cashout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import com.amillioncodelines.mypocket.walletcore.ledger.application.Ledger;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.rejection.domain.OperationType;
import com.amillioncodelines.mypocket.walletcore.rejection.infrastructure.RejectedOperationRepository;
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
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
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
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class WithdrawalTest {

    private static final String DESTINATION = "CBU 0170099220000067797370";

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
    RejectedOperationRepository rejected;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MeterRegistry meters;

    @Test
    @DisplayName("CO1, CO5: a withdrawal is accepted as PENDING and its money moves to WITHDRAWALS_IN_TRANSIT at once")
    void requestsWithdrawal() throws Exception {
        var ana = register();
        fund(ars(ana), "100.00");

        var body = withdraw(ana, newKey(), ars(ana).id(), "30.50", DESTINATION)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.walletId").value(ars(ana).id().toString()))
                .andExpect(jsonPath("$.currency").value("ARS"))
                .andExpect(jsonPath("$.amount").value("30.50"))
                .andExpect(jsonPath("$.destination").value(DESTINATION))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.createdAt").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = JsonPath.read(body, "$.id");

        assertThat(balance(ars(ana))).isEqualByComparingTo("69.50");
        var posted = ledger.findByReference(TransactionType.WITHDRAWAL, id).orElseThrow();
        assertThat(posted.transaction().money()).isEqualTo(Money.of("30.50", Currency.ARS));
        assertThat(posted.debitedWalletId()).isEqualTo(ars(ana).id());
        assertThat(posted.creditedWalletId())
                .isEqualTo(systemWallets.id(SystemPurpose.WITHDRAWALS_IN_TRANSIT, Currency.ARS));
    }

    @Test
    @DisplayName(
            "CO1: the destination has 1 to 100 letters, digits, spaces or . _ : - and at least one letter or digit")
    void validatesDestination() throws Exception {
        var ana = register();
        fund(ars(ana), "10.00");

        for (var invalid : new String[] {"", "   ", "-._:", "x".repeat(101), "alias@bank", "a\\nb", "ñandú"}) {
            withdraw(ana, newKey(), ars(ana).id(), "1.00", invalid)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors[0].field").value("destination"));
        }
        withdraw(ana, newKey(), ars(ana).id(), "1.00", null).andExpect(status().isBadRequest());
        for (var valid : new String[] {"x".repeat(100), "alias.mi_cuenta-1", "bank:123 456"}) {
            withdraw(ana, newKey(), ars(ana).id(), "1.00", valid).andExpect(status().isAccepted());
        }
        assertThat(balance(ars(ana))).isEqualByComparingTo("7.00");
    }

    @Test
    @DisplayName("W10: a customer cannot withdraw from a wallet they do not own")
    void rejectsSomeoneElsesWallet() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(bruno), "10.00");

        withdraw(ana, newKey(), ars(bruno).id(), "1.00", DESTINATION)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WALLET_NOT_FOUND"));
        assertThat(balance(ars(bruno))).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("CO2, W3: only a wallet that can send money can request a withdrawal")
    void respectsWalletStatus() throws Exception {
        // A closed wallet is not found at all (W10): ClosedWalletVisibilityTest.
        for (var status : new String[] {"DEBIT_BLOCKED", "FROZEN"}) {
            var ana = register();
            fund(ars(ana), "10.00");
            setStatus(ars(ana), status);

            withdraw(ana, newKey(), ars(ana).id(), "1.00", DESTINATION)
                    .andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("WALLET_CANNOT_SEND"));
            assertThat(balance(ars(ana))).isEqualByComparingTo("10.00");
            assertThat(withdrawalsOf(ars(ana))).isZero();
        }
    }

    @Test
    @DisplayName("CO2: the balance must cover the amount; otherwise nothing changes")
    void rejectsInsufficientFunds() throws Exception {
        var ana = register();
        fund(ars(ana), "10.00");

        withdraw(ana, newKey(), ars(ana).id(), "10.01", DESTINATION)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        assertThat(balance(ars(ana))).isEqualByComparingTo("10.00");
        assertThat(withdrawalsOf(ars(ana))).isZero();
        withdraw(ana, newKey(), ars(ana).id(), "10.00", DESTINATION).andExpect(status().isAccepted());
        assertThat(balance(ars(ana))).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("CO2, L4: concurrent withdrawals never take more than the balance")
    void concurrentWithdrawals() throws Exception {
        var ana = register();
        fund(ars(ana), "100.00");
        var requests = new ArrayList<Callable<Integer>>();
        for (int i = 0; i < 20; i++) {
            requests.add(() -> withdraw(ana, newKey(), ars(ana).id(), "10.00", DESTINATION)
                    .andReturn()
                    .getResponse()
                    .getStatus());
        }

        var statuses = new ArrayList<Integer>();
        try (var pool = Executors.newFixedThreadPool(20)) {
            for (var result : pool.invokeAll(requests)) {
                statuses.add(result.get());
            }
        }

        assertThat(statuses).filteredOn(s -> s == 202).hasSize(10);
        assertThat(statuses).filteredOn(s -> s == 422).hasSize(10);
        assertThat(balance(ars(ana))).isEqualByComparingTo("0.00");
        assertThat(withdrawalsOf(ars(ana))).isEqualTo(10);
    }

    @Test
    @DisplayName("CO3: the amount cannot exceed the per-operation limit of the currency")
    void respectsPerOperationLimit() throws Exception {
        var ana = register();
        fund(ars(ana), "2000000.00");
        fund(usd(ana), "10000.00");

        withdraw(ana, newKey(), ars(ana).id(), "1000000.01", DESTINATION)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("LIMIT_EXCEEDED"));
        withdraw(ana, newKey(), usd(ana).id(), "5000.01", DESTINATION)
                .andExpect(jsonPath("$.code").value("LIMIT_EXCEEDED"));
        withdraw(ana, newKey(), ars(ana).id(), "1000000.00", DESTINATION).andExpect(status().isAccepted());
        withdraw(ana, newKey(), usd(ana).id(), "5000.00", DESTINATION).andExpect(status().isAccepted());
    }

    @Test
    @DisplayName("CO4: a wallet's withdrawals in one day cannot exceed the daily limit of the currency")
    void respectsDailyLimit() throws Exception {
        var ana = register();
        fund(ars(ana), "2000000.01");

        withdraw(ana, newKey(), ars(ana).id(), "1000000.00", DESTINATION).andExpect(status().isAccepted());
        withdraw(ana, newKey(), ars(ana).id(), "1000000.00", DESTINATION).andExpect(status().isAccepted());
        withdraw(ana, newKey(), ars(ana).id(), "0.01", DESTINATION)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("DAILY_LIMIT_EXCEEDED"));
        assertThat(balance(ars(ana))).isEqualByComparingTo("0.01");
        assertThat(rejected.findByUserId(ana.user().id()))
                .singleElement()
                .satisfies(record -> assertThat(record.reason()).isEqualTo("DAILY_LIMIT_EXCEEDED"));
    }

    @Test
    @DisplayName(
            "CO4: pending and completed withdrawals of the current day in the platform time zone count; failed ones do not")
    void dailyLimitCountsTheRightWithdrawals() throws Exception {
        var ana = register();
        fund(usd(ana), "5000.01");
        var zone = ZoneId.of("America/Argentina/Buenos_Aires");
        var startOfDay = LocalDate.now(zone).atStartOfDay(zone).toInstant();
        // Yesterday in Buenos Aires, but already today in UTC.
        insertWithdrawal(usd(ana), "5000.00", "COMPLETED", startOfDay.minusSeconds(1));
        insertWithdrawal(usd(ana), "5000.00", "FAILED", startOfDay.plusSeconds(1));
        insertWithdrawal(usd(ana), "2500.00", "COMPLETED", startOfDay);
        insertWithdrawal(usd(ana), "2500.00", "PENDING", startOfDay.plusSeconds(1));

        withdraw(ana, newKey(), usd(ana).id(), "5000.00", DESTINATION).andExpect(status().isAccepted());
        withdraw(ana, newKey(), usd(ana).id(), "0.01", DESTINATION)
                .andExpect(jsonPath("$.code").value("DAILY_LIMIT_EXCEEDED"));
    }

    @Test
    @DisplayName("CO4: concurrent withdrawals cannot together exceed the daily limit")
    void dailyLimitUnderConcurrency() throws Exception {
        var ana = register();
        fund(ars(ana), "5000000.00");
        var requests = new ArrayList<Callable<Integer>>();
        for (int i = 0; i < 5; i++) {
            requests.add(() -> withdraw(ana, newKey(), ars(ana).id(), "1000000.00", DESTINATION)
                    .andReturn()
                    .getResponse()
                    .getStatus());
        }

        var statuses = new ArrayList<Integer>();
        try (var pool = Executors.newFixedThreadPool(5)) {
            for (var result : pool.invokeAll(requests)) {
                statuses.add(result.get());
            }
        }

        assertThat(statuses).filteredOn(s -> s == 202).hasSize(2);
        assertThat(statuses).filteredOn(s -> s == 422).hasSize(3);
        assertThat(balance(ars(ana))).isEqualByComparingTo("3000000.00");
    }

    @Test
    @DisplayName("I1: a missing Idempotency-Key is rejected")
    void requiresIdempotencyKey() throws Exception {
        var ana = register();
        fund(ars(ana), "10.00");

        mockMvc.perform(post("/api/v1/wallets/" + ars(ana).id() + "/withdrawals")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("1.00", DESTINATION)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
        withdraw(ana, "with space", ars(ana).id(), "1.00", DESTINATION).andExpect(status().isBadRequest());
        assertThat(balance(ars(ana))).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("I3: repeating a withdrawal returns the original response, marked as replayed, and moves no money")
    void replaysWithdrawal() throws Exception {
        var ana = register();
        fund(ars(ana), "10.00");
        var key = newKey();

        var first = withdraw(ana, key, ars(ana).id(), "3.00", DESTINATION)
                .andExpect(status().isAccepted())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        var repeated = withdraw(ana, key, ars(ana).id(), "3.0", DESTINATION)
                .andExpect(status().isAccepted())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(repeated).isEqualTo(first);
        assertThat(balance(ars(ana))).isEqualByComparingTo("7.00");
        assertThat(withdrawalsOf(ars(ana))).isEqualTo(1);
    }

    @Test
    @DisplayName("I4: reusing a key for another withdrawal or for a transfer is rejected")
    void rejectsKeyReuse() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");
        var key = newKey();
        withdraw(ana, key, ars(ana).id(), "3.00", DESTINATION).andExpect(status().isAccepted());

        withdraw(ana, key, ars(ana).id(), "3.00", "another account")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        withdraw(ana, key, usd(ana).id(), "3.00", DESTINATION).andExpect(status().isConflict());
        mockMvc.perform(post("/api/v1/transfers")
                        .header(HttpHeaders.AUTHORIZATION, bearer(ana))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"sourceWalletId": "%s", "destinationAccountNumber": "%s", "amount": "3.00"}
                                """.formatted(ars(ana).id(), ars(bruno).accountNumber())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
        assertThat(balance(ars(ana))).isEqualByComparingTo("7.00");
    }

    @Test
    @DisplayName("I6: a withdrawal rejected by a business rule can be retried with the same key")
    void retriesRejectedWithdrawal() throws Exception {
        var ana = register();
        var key = newKey();
        withdraw(ana, key, ars(ana).id(), "5.00", DESTINATION)
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"));

        fund(ars(ana), "5.00");

        withdraw(ana, key, ars(ana).id(), "5.00", DESTINATION)
                .andExpect(status().isAccepted())
                .andExpect(header().doesNotExist("Idempotent-Replayed"));
        assertThat(balance(ars(ana))).isEqualByComparingTo("0.00");
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("R1, CO1: rejected withdrawals are recorded with their reason, never with the destination")
    void recordsRejectedWithdrawals(CapturedOutput output) throws Exception {
        var ana = register();
        fund(ars(ana), "1.00");
        var secret = "secret-destination-" + UUID.randomUUID();
        withdraw(ana, newKey(), ars(ana).id(), "2.00", secret).andExpect(status().isUnprocessableContent());
        var unknownWallet = UUID.randomUUID();
        withdraw(ana, newKey(), unknownWallet, "1.00", secret).andExpect(status().isNotFound());
        withdraw(ana, newKey(), ars(ana).id(), "0.001", secret).andExpect(status().isBadRequest());

        var records = rejected.findByUserId(ana.user().id());
        assertThat(records).hasSize(2);
        assertThat(records)
                .anySatisfy(record -> {
                    assertThat(record.type()).isEqualTo(OperationType.WITHDRAWAL);
                    assertThat(record.reason()).isEqualTo("INSUFFICIENT_FUNDS");
                    assertThat(record.sourceWalletId()).isEqualTo(ars(ana).id());
                    assertThat(record.destinationAccountNumber()).isNull();
                    assertThat(record.amount()).isEqualByComparingTo("2.00");
                    assertThat(record.currency()).isEqualTo(Currency.ARS);
                })
                .anySatisfy(record -> {
                    assertThat(record.reason()).isEqualTo("WALLET_NOT_FOUND");
                    assertThat(record.sourceWalletId()).isEqualTo(unknownWallet);
                    assertThat(record.currency()).isNull();
                });
        assertThat(jdbc.queryForObject(
                        "select count(*) from rejected_operations where cast(rejected_operations as text) like ?",
                        Long.class,
                        "%" + secret + "%"))
                .isZero();
        assertThat(output).contains("Withdrawal rejected").doesNotContain(secret);
    }

    @Test
    @DisplayName("S4, CO1: a withdrawal is visible to the owner of its wallet only")
    void withdrawalVisibility() throws Exception {
        var ana = register();
        var bruno = register();
        fund(ars(ana), "10.00");
        var created = withdraw(ana, newKey(), ars(ana).id(), "2.00", DESTINATION)
                .andReturn()
                .getResponse()
                .getContentAsString();
        String id = JsonPath.read(created, "$.id");

        mockMvc.perform(get("/api/v1/withdrawals/" + id).header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.amount").value("2.00"))
                .andExpect(jsonPath("$.destination").value(DESTINATION))
                .andExpect(jsonPath("$.status").value("PENDING"));
        mockMvc.perform(get("/api/v1/withdrawals/" + id).header(HttpHeaders.AUTHORIZATION, bearer(bruno)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/withdrawals/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, bearer(ana)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_NOT_FOUND"));
    }

    @Test
    @DisplayName("O2: rejected withdrawals are counted by reason; accepted ones and requests with a reused key are not")
    void countsRejectedWithdrawals() throws Exception {
        var ana = register();
        fund(ars(ana), "10.00");
        var before = rejections("INSUFFICIENT_FUNDS");

        withdraw(ana, newKey(), ars(ana).id(), "11.00", DESTINATION).andExpect(status().isUnprocessableContent());
        var key = newKey();
        withdraw(ana, key, ars(ana).id(), "1.00", DESTINATION).andExpect(status().isAccepted());
        withdraw(ana, key, ars(ana).id(), "2.00", DESTINATION).andExpect(status().isConflict());

        assertThat(rejections("INSUFFICIENT_FUNDS")).isEqualTo(before + 1);
        assertThat(rejections("IDEMPOTENCY_KEY_REUSED")).isZero();
    }

    private ResultActions withdraw(Registration user, String key, UUID walletId, String amount, String destination)
            throws Exception {
        return mockMvc.perform(post("/api/v1/wallets/" + walletId + "/withdrawals")
                .header(HttpHeaders.AUTHORIZATION, bearer(user))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body(amount, destination)));
    }

    private static String body(String amount, String destination) {
        var destinationJson = destination == null ? "null" : "\"" + destination + "\"";
        return """
                {"amount": "%s", "destination": %s}
                """.formatted(amount, destinationJson);
    }

    private void fund(Wallet wallet, String amount) {
        tx.executeWithoutResult(status -> ledger.move(
                TransactionType.CASH_IN,
                Money.of(amount, wallet.currency()),
                null,
                systemWallets.id(SystemPurpose.EXTERNAL, wallet.currency()),
                wallet.id()));
    }

    private void setStatus(Wallet wallet, String status) {
        jdbc.update("update wallets set status = ? where id = ?", status, wallet.id());
    }

    private void insertWithdrawal(Wallet wallet, String amount, String status, Instant createdAt) {
        jdbc.update(
                """
                insert into withdrawals (id, wallet_id, currency, amount, destination, status, created_at, settled_at,
                    payout_state, payout_attempts)
                values (gen_random_uuid(), ?, ?, ?, 'earlier', ?, ?, ?, 'REQUESTED', 1)""",
                wallet.id(),
                wallet.currency().name(),
                new BigDecimal(amount),
                status,
                Timestamp.from(createdAt),
                status.equals("PENDING") ? null : Timestamp.from(createdAt));
    }

    private long withdrawalsOf(Wallet wallet) {
        return jdbc.queryForObject("select count(*) from withdrawals where wallet_id = ?", Long.class, wallet.id());
    }

    private double rejections(String reason) {
        var counter = meters.find("mypocket.withdrawal.rejected")
                .tag("reason", reason)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private Registration register() {
        return registrationService.registerCustomer("withdrawal-" + UUID.randomUUID() + "@example.com", "secret-pass");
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

    private BigDecimal balance(Wallet wallet) {
        return wallets.findById(wallet.id()).orElseThrow().balance();
    }

    private String bearer(Registration registration) {
        return "Bearer "
                + loginService.login(registration.user().email(), "secret-pass").value();
    }

    private static String newKey() {
        return "key-" + UUID.randomUUID();
    }
}
