package com.amillioncodelines.mypocket.walletcore.cashout;

import static com.amillioncodelines.mypocket.walletcore.ProviderWebhook.signed;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.FakePayoutProvider;
import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import com.amillioncodelines.mypocket.walletcore.ManualPayoutTimer;
import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutDispatcher;
import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutProvider.Cancellation;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.PayoutState;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus;
import com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.WithdrawalRepository;
import com.amillioncodelines.mypocket.walletcore.ledger.application.Ledger;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import com.amillioncodelines.mypocket.walletcore.user.application.LoginService;
import com.amillioncodelines.mypocket.walletcore.user.application.RegistrationService;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import com.jayway.jsonpath.JsonPath;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
class PayoutReconciliationTest {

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
    PayoutDispatcher dispatcher;

    @Autowired
    FakePayoutProvider provider;

    @Autowired
    ManualPayoutTimer timer;

    @Autowired
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("CO12, CO13: a payout not settled in time is cancelled, and only then the money returns to the wallet")
    void cancelsOverduePayout() throws Exception {
        var customer = customer();
        var id = acceptedWithdrawal(customer);
        assertThat(provider.cancellations(id)).isZero();

        dueNow(id);
        timer.run(id);

        var failed = withdrawals.findById(id).orElseThrow();
        assertThat(provider.cancellations(id)).isEqualTo(1);
        assertThat(failed.status()).isEqualTo(WithdrawalStatus.FAILED);
        assertThat(failed.payoutState()).isEqualTo(PayoutState.CANCELLATION_REQUESTED);
        assertThat(failed.providerReference()).isEqualTo("CANCEL-CANCELLED-" + id);
        assertThat(failed.settledAt()).isNotNull();
        assertThat(balance(customer)).isEqualByComparingTo("100.00");
        var reversal = ledger.findByReference(TransactionType.WITHDRAWAL_REVERSAL, id.toString())
                .orElseThrow();
        assertThat(reversal.creditedWalletId()).isEqualTo(customer.walletId());
        assertThat(timer.scheduled(id)).isEmpty();
    }

    @Test
    @DisplayName("CO12: the deadline is not reached before 24 hours after the provider accepted the payout")
    void waitsForTheDeadline() throws Exception {
        var customer = customer();
        var id = acceptedWithdrawal(customer);
        var accepted = withdrawals.findById(id).orElseThrow();
        assertThat(timer.scheduled(id))
                .containsExactly(accepted.payoutAcceptedAt().plus(Duration.ofHours(24)));

        timer.run(id);

        assertThat(provider.cancellations(id))
                .as("timer fired early: not due yet")
                .isZero();
        assertThat(withdrawals.findById(id).orElseThrow().payoutState()).isEqualTo(PayoutState.REQUESTED);
    }

    @Test
    @DisplayName("CO13: if the provider reports the payout as paid, the withdrawal is completed")
    void completesPaidPayout() throws Exception {
        var customer = customer();
        var id = acceptedWithdrawal(customer);
        provider.answerCancellation(id, Cancellation.Answer.PAID);

        dueNow(id);
        timer.run(id);

        var completed = withdrawals.findById(id).orElseThrow();
        assertThat(completed.status()).isEqualTo(WithdrawalStatus.COMPLETED);
        assertThat(completed.providerReference()).isEqualTo("CANCEL-PAID-" + id);
        assertThat(balance(customer)).isEqualByComparingTo("70.00");
        assertThat(ledger.findByReference(TransactionType.WITHDRAWAL_SETTLEMENT, id.toString()))
                .isPresent();
        assertThat(ledger.findByReference(TransactionType.WITHDRAWAL_REVERSAL, id.toString()))
                .isEmpty();
    }

    @Test
    @DisplayName(
            "CO13: while the cancellation is in progress or the provider unreachable, it is asked again 15 minutes later")
    void asksAgainLater() throws Exception {
        var customer = customer();
        var id = acceptedWithdrawal(customer);
        provider.answerCancellation(id, Cancellation.Answer.IN_PROGRESS);

        dueNow(id);
        var beforeAsking = Instant.now();
        timer.run(id);

        var pending = withdrawals.findById(id).orElseThrow();
        assertThat(pending.status()).isEqualTo(WithdrawalStatus.PENDING);
        assertThat(pending.payoutState()).isEqualTo(PayoutState.CANCELLATION_REQUESTED);
        assertThat(pending.nextAttemptAt())
                .isAfterOrEqualTo(beforeAsking.plus(Duration.ofMinutes(15)).minusMillis(1))
                .isBefore(Instant.now().plus(Duration.ofMinutes(15)));
        assertThat(timer.scheduled(id)).containsExactly(pending.nextAttemptAt());
        assertThat(balance(customer)).as("money stays in transit").isEqualByComparingTo("70.00");

        provider.fail(id);
        dueNow(id);
        timer.run(id);
        assertThat(provider.cancellations(id)).isEqualTo(2);
        assertThat(withdrawals.findById(id).orElseThrow().status()).isEqualTo(WithdrawalStatus.PENDING);
        assertThat(timer.scheduled(id)).hasSize(1);

        provider.recover(id);
        provider.answerCancellation(id, Cancellation.Answer.CANCELLED);
        dueNow(id);
        timer.run(id);
        assertThat(withdrawals.findById(id).orElseThrow().status()).isEqualTo(WithdrawalStatus.FAILED);
        assertThat(balance(customer)).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("CO12, CO13: a payout request never delivered is cancelled right away")
    void cancelsUndeliveredPayout() throws Exception {
        var customer = customer();
        var id = withdrawal(customer);
        provider.fail(id);
        jdbc.update("update withdrawals set created_at = now() - interval '6 hours' where id = ?", id);
        timer.run(id);
        assertThat(withdrawals.findById(id).orElseThrow().payoutState()).isEqualTo(PayoutState.CANCELLATION_REQUESTED);

        provider.recover(id);
        timer.run(id);

        assertThat(provider.cancellations(id)).isEqualTo(1);
        assertThat(withdrawals.findById(id).orElseThrow().status()).isEqualTo(WithdrawalStatus.FAILED);
        assertThat(balance(customer)).isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("CO8, CO12: a payout settled before the deadline is never cancelled")
    void settledBeforeDeadline() throws Exception {
        var customer = customer();
        var id = acceptedWithdrawal(customer);
        mockMvc.perform(signed(
                        "/api/v1/webhooks/withdrawals/" + id + "/settlement",
                        "{\"withdrawalId\": \"%s\", \"outcome\": \"COMPLETED\", \"reference\": \"PAY-1\"}"
                                .formatted(id)))
                .andExpect(status().isOk());

        timer.run(id);
        dispatcher.advance(id);

        assertThat(provider.cancellations(id)).isZero();
        assertThat(withdrawals.findById(id).orElseThrow().status()).isEqualTo(WithdrawalStatus.COMPLETED);
    }

    @Test
    @DisplayName("CO13: a settlement racing the cancellation never moves the money twice")
    void settlementRacingCancellation() throws Exception {
        for (int round = 0; round < 10; round++) {
            var customer = customer();
            var id = acceptedWithdrawal(customer);
            dueNow(id);
            var tasks = new ArrayList<Callable<Integer>>();
            tasks.add(() -> {
                timer.run(id);
                return 0;
            });
            tasks.add(() -> mockMvc.perform(signed(
                            "/api/v1/webhooks/withdrawals/" + id + "/settlement",
                            "{\"withdrawalId\": \"%s\", \"outcome\": \"COMPLETED\", \"reference\": \"PAY-RACE\"}"
                                    .formatted(id)))
                    .andReturn()
                    .getResponse()
                    .getStatus());

            try (var pool = Executors.newFixedThreadPool(2)) {
                for (var result : pool.invokeAll(tasks)) {
                    result.get();
                }
            }

            var status = withdrawals.findById(id).orElseThrow().status();
            assertThat(status).isIn(WithdrawalStatus.COMPLETED, WithdrawalStatus.FAILED);
            assertThat(jdbc.queryForObject(
                            "select count(*) from transactions where external_reference = ? and type <> 'WITHDRAWAL'",
                            Long.class,
                            id.toString()))
                    .isEqualTo(1);
            assertThat(balance(customer)).isEqualByComparingTo(status == WithdrawalStatus.FAILED ? "100.00" : "70.00");
        }
    }

    @Test
    @DisplayName(
            "CO12: a step that finds its withdrawal locked, for example by a settlement that rolls back, runs again later")
    void stepFindingTheWithdrawalLocked() throws Exception {
        var customer = customer();
        var id = acceptedWithdrawal(customer);
        dueNow(id);
        var locked = new CountDownLatch(1);
        var release = new CountDownLatch(1);

        try (var pool = Executors.newSingleThreadExecutor()) {
            var holder = pool.submit(() -> tx.executeWithoutResult(status -> {
                jdbc.queryForList("select id from withdrawals where id = ? for update", id);
                locked.countDown();
                awaitQuietly(release);
                status.setRollbackOnly();
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();

            var beforeStep = Instant.now();
            timer.run(id);

            assertThat(provider.cancellations(id)).isZero();
            assertThat(timer.scheduled(id))
                    .singleElement()
                    .satisfies(at -> assertThat(at).isAfter(beforeStep));
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }

        timer.run(id);
        assertThat(provider.cancellations(id)).isEqualTo(1);
        assertThat(withdrawals.findById(id).orElseThrow().status()).isEqualTo(WithdrawalStatus.FAILED);
        assertThat(balance(customer)).isEqualByComparingTo("100.00");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Pretends the stored step time has come, as it would after waiting. */
    private void dueNow(UUID id) {
        jdbc.update("update withdrawals set next_attempt_at = now() - interval '1 second' where id = ?", id);
    }

    private record Customer(String bearer, UUID walletId) {}

    private Customer customer() {
        var registration = registrationService.registerCustomer(
                "reconciliation-" + UUID.randomUUID() + "@example.com", "secret-pass");
        var wallet = registration.wallets().stream()
                .filter(w -> w.currency() == Currency.ARS)
                .findFirst()
                .orElseThrow();
        tx.executeWithoutResult(status -> ledger.move(
                TransactionType.CASH_IN,
                Money.of("100.00", Currency.ARS),
                null,
                systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS),
                wallet.id()));
        var token =
                loginService.login(registration.user().email(), "secret-pass").value();
        return new Customer("Bearer " + token, wallet.id());
    }

    private UUID withdrawal(Customer customer) throws Exception {
        var body = mockMvc.perform(post("/api/v1/wallets/" + customer.walletId() + "/withdrawals")
                        .header(HttpHeaders.AUTHORIZATION, customer.bearer())
                        .header("Idempotency-Key", "key-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\": \"30.00\", \"destination\": \"CBU 1\"}"))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID acceptedWithdrawal(Customer customer) throws Exception {
        var id = withdrawal(customer);
        timer.run(id);
        assertThat(withdrawals.findById(id).orElseThrow().payoutState()).isEqualTo(PayoutState.REQUESTED);
        return id;
    }

    private BigDecimal balance(Customer customer) {
        return wallets.findById(customer.walletId()).orElseThrow().balance();
    }
}
