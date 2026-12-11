package com.amillioncodelines.mypocket.walletcore.cashout;

import static com.amillioncodelines.mypocket.walletcore.ProviderWebhook.signed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.FakePayoutProvider;
import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import com.amillioncodelines.mypocket.walletcore.ManualPayoutTimer;
import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutDispatcher;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus;
import com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.WithdrawalRepository;
import com.amillioncodelines.mypocket.walletcore.ledger.application.Ledger;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.ledger.infrastructure.LedgerEntryRepository;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import com.amillioncodelines.mypocket.walletcore.user.application.LoginService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import com.jayway.jsonpath.JsonPath;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class WithdrawalSettlementTest {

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
    WithdrawalRepository withdrawals;

    @Autowired
    LedgerEntryRepository entries;

    @Autowired
    PayoutDispatcher dispatcher;

    @Autowired
    FakePayoutProvider provider;

    @Autowired
    ManualPayoutTimer timer;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MeterRegistry meters;

    @Test
    @DisplayName("CO6, CO7: a completed withdrawal moves its money from WITHDRAWALS_IN_TRANSIT to EXTERNAL")
    void completes() throws Exception {
        var customer = customer("100.00");
        var id = withdraw(customer, "30.00");

        settle(id, "COMPLETED", "PAY-1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.withdrawalId").value(id.toString()))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.reference").value("PAY-1"))
                .andExpect(jsonPath("$.settledAt").isNotEmpty());

        var posted = ledger.findByReference(TransactionType.WITHDRAWAL_SETTLEMENT, id.toString())
                .orElseThrow();
        assertThat(posted.transaction().money()).isEqualTo(Money.of("30.00", Currency.ARS));
        assertThat(posted.debitedWalletId()).isEqualTo(inTransit());
        assertThat(posted.creditedWalletId()).isEqualTo(systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS));
        assertThat(balance(customer)).isEqualByComparingTo("70.00");
        mockMvc.perform(get("/api/v1/withdrawals/" + id).header(HttpHeaders.AUTHORIZATION, customer.bearer()))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.settledAt").isNotEmpty());
    }

    @Test
    @DisplayName("CO7, CO4: a failed withdrawal returns its money to the wallet and stops counting for the daily limit")
    void fails() throws Exception {
        var customer = customer("2000000.00");
        var id = withdraw(customer, "1000000.00");
        withdraw(customer, "1000000.00");

        settle(id, "FAILED", "PAY-2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"));

        var posted = ledger.findByReference(TransactionType.WITHDRAWAL_REVERSAL, id.toString())
                .orElseThrow();
        assertThat(posted.debitedWalletId()).isEqualTo(inTransit());
        assertThat(posted.creditedWalletId()).isEqualTo(customer.walletId());
        assertThat(balance(customer)).isEqualByComparingTo("1000000.00");
        assertThat(entries.computedBalance(customer.walletId())).isEqualByComparingTo("1000000.00");
        withdrawRequest(customer, "1000000.00").andExpect(status().isAccepted());
    }

    @Test
    @DisplayName("CO8: repeating a settlement is accepted with no effect; another outcome or reference is rejected")
    void repeatedSettlement() throws Exception {
        var customer = customer("100.00");
        var id = withdraw(customer, "30.00");
        var first = settle(id, "COMPLETED", "PAY-3").andReturn().getResponse().getContentAsString();

        var repeated = settle(id, "COMPLETED", "PAY-3")
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(repeated).isEqualTo(first);

        settle(id, "FAILED", "PAY-3")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_ALREADY_SETTLED"));
        settle(id, "COMPLETED", "PAY-OTHER")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_ALREADY_SETTLED"));
        assertThat(settlementsOf(id)).isEqualTo(1);
        assertThat(balance(customer)).isEqualByComparingTo("70.00");
    }

    @Test
    @DisplayName("CO8: concurrent settlements with different outcomes apply exactly one of them")
    void concurrentSettlements() throws Exception {
        var customer = customer("100.00");
        var id = withdraw(customer, "30.00");
        var deliveries = new ArrayList<Callable<MockHttpServletResponse>>();
        for (int i = 0; i < 10; i++) {
            var outcome = i % 2 == 0 ? "COMPLETED" : "FAILED";
            deliveries.add(
                    () -> settle(id, outcome, "PAY-" + outcome).andReturn().getResponse());
        }

        var responses = new ArrayList<MockHttpServletResponse>();
        try (var pool = Executors.newFixedThreadPool(10)) {
            for (var result : pool.invokeAll(deliveries)) {
                responses.add(result.get());
            }
        }

        var status = withdrawals.findById(id).orElseThrow().status();
        var winner = status.name();
        assertThat(responses).allSatisfy(response -> {
            var body = response.getContentAsString();
            if (body.contains("PAY-" + winner)) {
                assertThat(response.getStatus()).isEqualTo(200);
            } else {
                assertThat(response.getStatus()).isEqualTo(409);
            }
        });
        assertThat(responses).filteredOn(r -> r.getStatus() == 200).hasSize(5);
        assertThat(settlementsOf(id)).isEqualTo(1);
        assertThat(balance(customer)).isEqualByComparingTo(status == WithdrawalStatus.FAILED ? "100.00" : "70.00");
    }

    @Test
    @DisplayName("CO9, W4: a withdrawal is settled whatever the status of its wallet")
    void settlesWhateverWalletStatus() throws Exception {
        for (var walletStatus : new String[] {"DEBIT_BLOCKED", "FROZEN"}) {
            var customer = customer("100.00");
            var failed = withdraw(customer, "30.00");
            var completed = withdraw(customer, "20.00");
            jdbc.update("update wallets set status = ? where id = ?", walletStatus, customer.walletId());

            settle(failed, "FAILED", "PAY-F").andExpect(status().isOk());
            settle(completed, "COMPLETED", "PAY-C").andExpect(status().isOk());

            assertThat(balance(customer)).isEqualByComparingTo("80.00");
        }
    }

    @Test
    @DisplayName("CO8, ADR-0011: a settled withdrawal gets no further payout request")
    void settlementStopsPayoutRetries() throws Exception {
        var customer = customer("100.00");
        var id = withdraw(customer, "30.00");
        provider.fail(id);
        timer.run(id);
        assertThat(provider.calls(id)).isEqualTo(1);

        settle(id, "COMPLETED", "PAY-4").andExpect(status().isOk());
        assertThat(withdrawals.findById(id).orElseThrow().nextAttemptAt()).isNull();
        // Even a timer set before the settlement, firing now, finds nothing to send.
        jdbc.update("update withdrawals set next_attempt_at = now() - interval '1 second' where id = ?", id);
        timer.run(id);
        dispatcher.advance(id);

        assertThat(provider.calls(id)).isEqualTo(1);
    }

    @Test
    @DisplayName(
            "O6: the withdrawals waiting for their settlement and the age of the oldest are read from the database")
    void countsPendingWithdrawals() throws Exception {
        var customer = customer("100.00");
        var before = pendingWithdrawals();

        var id = withdraw(customer, "30.00");
        jdbc.update("update withdrawals set created_at = created_at - interval '30 days' where id = ?", id);
        assertThat(pendingWithdrawals()).isEqualTo(before + 1);
        assertThat(oldestPendingWithdrawalAge(TimeUnit.DAYS)).isGreaterThanOrEqualTo(30);

        settle(id, "COMPLETED", "PAY-O6").andExpect(status().isOk());
        assertThat(pendingWithdrawals()).isEqualTo(before);
        assertThat(oldestPendingWithdrawalAge(TimeUnit.DAYS)).isLessThan(30);
    }

    @Test
    @DisplayName("CO6, S5: settlements need a valid signature, a known withdrawal and a valid outcome and reference")
    void rejectsInvalidSettlements() throws Exception {
        var customer = customer("100.00");
        var id = withdraw(customer, "30.00");
        var path = "/api/v1/webhooks/withdrawals/" + id + "/settlement";

        mockMvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body(id, "COMPLETED", "PAY-5")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_SIGNATURE"));
        settle(UUID.randomUUID(), "COMPLETED", "PAY-5")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_NOT_FOUND"));
        settle(id, "PENDING", "PAY-5").andExpect(status().isBadRequest());
        settle(id, "COMPLETED", "with space").andExpect(status().isBadRequest());
        mockMvc.perform(signed("/api/v1/webhooks/withdrawals/not-a-uuid/settlement", body(id, "COMPLETED", "PAY-5")))
                .andExpect(status().isBadRequest());

        assertThat(withdrawals.findById(id).orElseThrow().status()).isEqualTo(WithdrawalStatus.PENDING);
        assertThat(balance(customer)).isEqualByComparingTo("70.00");
    }

    @Test
    @DisplayName("S6: a settlement signed for one withdrawal cannot be replayed on another withdrawal")
    void rejectsReplayOnAnotherWithdrawal() throws Exception {
        var customer = customer("100.00");
        var first = withdraw(customer, "30.00");
        var second = withdraw(customer, "20.00");
        var signedForFirst = body(first, "FAILED", "PAY-6");
        settle(first, "FAILED", "PAY-6").andExpect(status().isOk());

        mockMvc.perform(signed("/api/v1/webhooks/withdrawals/" + second + "/settlement", signedForFirst))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("WITHDRAWAL_ID_MISMATCH"));
        mockMvc.perform(signed("/api/v1/webhooks/withdrawals/" + second + "/settlement", """
                        {"outcome": "FAILED", "reference": "PAY-6"}
                        """))
                .andExpect(status().isBadRequest());

        assertThat(withdrawals.findById(second).orElseThrow().status()).isEqualTo(WithdrawalStatus.PENDING);
        assertThat(balance(customer)).isEqualByComparingTo("80.00");
    }

    @Test
    @DisplayName("CO8, CO13: the database refuses to both complete and reverse the same withdrawal")
    void neverBothOutcomes() throws Exception {
        var customer = customer("100.00");
        var id = withdraw(customer, "30.00");
        var inTransit = inTransit();
        tx.executeWithoutResult(status -> ledger.move(
                TransactionType.WITHDRAWAL_SETTLEMENT,
                Money.of("30.00", Currency.ARS),
                id.toString(),
                inTransit,
                systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS)));

        assertThatThrownBy(() -> tx.executeWithoutResult(status -> ledger.move(
                        TransactionType.WITHDRAWAL_REVERSAL,
                        Money.of("30.00", Currency.ARS),
                        id.toString(),
                        inTransit,
                        customer.walletId())))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(balance(customer)).isEqualByComparingTo("70.00");
    }

    private ResultActions settle(UUID withdrawalId, String outcome, String reference) throws Exception {
        return mockMvc.perform(signed(
                "/api/v1/webhooks/withdrawals/" + withdrawalId + "/settlement",
                body(withdrawalId, outcome, reference)));
    }

    private static String body(UUID withdrawalId, String outcome, String reference) {
        return """
                {"withdrawalId": "%s", "outcome": "%s", "reference": "%s"}
                """.formatted(withdrawalId, outcome, reference);
    }

    private double pendingWithdrawals() {
        return meters.get("mypocket.withdrawal.pending").gauge().value();
    }

    private double oldestPendingWithdrawalAge(TimeUnit unit) {
        return meters.get("mypocket.withdrawal.pending.age").timeGauge().value(unit);
    }

    private long settlementsOf(UUID withdrawalId) {
        return jdbc.queryForObject(
                "select count(*) from transactions where external_reference = ? and type <> 'WITHDRAWAL'",
                Long.class,
                withdrawalId.toString());
    }

    private UUID inTransit() {
        return systemWallets.id(SystemPurpose.WITHDRAWALS_IN_TRANSIT, Currency.ARS);
    }

    private record Customer(String bearer, UUID walletId) {}

    private Customer customer(String balance) {
        var registration =
                registrationService.registerCustomer("settlement-" + UUID.randomUUID() + "@example.com", "secret-pass");
        var wallet = registration.wallets().stream()
                .filter(w -> w.currency() == Currency.ARS)
                .findFirst()
                .orElseThrow();
        tx.executeWithoutResult(status -> ledger.move(
                TransactionType.CASH_IN,
                Money.of(balance, Currency.ARS),
                null,
                systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS),
                wallet.id()));
        var token =
                loginService.login(registration.user().email(), "secret-pass").value();
        return new Customer("Bearer " + token, wallet.id());
    }

    private ResultActions withdrawRequest(Customer customer, String amount) throws Exception {
        return mockMvc.perform(post("/api/v1/wallets/" + customer.walletId() + "/withdrawals")
                .header(HttpHeaders.AUTHORIZATION, customer.bearer())
                .header("Idempotency-Key", "key-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"amount\": \"%s\", \"destination\": \"CBU 1\"}".formatted(amount)));
    }

    private UUID withdraw(Customer customer, String amount) throws Exception {
        var body = withdrawRequest(customer, amount)
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private BigDecimal balance(Customer customer) {
        return wallets.findById(customer.walletId()).orElseThrow().balance();
    }
}
