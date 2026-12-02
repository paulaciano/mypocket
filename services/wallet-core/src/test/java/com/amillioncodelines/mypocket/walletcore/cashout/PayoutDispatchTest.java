package com.amillioncodelines.mypocket.walletcore.cashout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.FakePayoutProvider;
import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
import com.amillioncodelines.mypocket.walletcore.ManualPayoutTimer;
import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutDispatcher;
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
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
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
class PayoutDispatchTest {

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
    @DisplayName("CO10: once the withdrawal is stored, its payout is requested at once, once, with its id")
    void requestsPayout() throws Exception {
        var beforeRequest = Instant.now();
        var id = withdrawal("10.00");
        var stored = withdrawals.findById(id).orElseThrow();
        assertThat(stored.payoutState()).isEqualTo(PayoutState.TO_REQUEST);
        assertThat(timer.scheduled(id))
                .singleElement()
                .satisfies(at -> assertThat(at).isBetween(beforeRequest.minusMillis(1), Instant.now()));

        timer.run(id);
        dispatcher.advance(id);

        var accepted = withdrawals.findById(id).orElseThrow();
        assertThat(provider.calls(id)).isEqualTo(1);
        assertThat(accepted.payoutState()).isEqualTo(PayoutState.REQUESTED);
        assertThat(accepted.payoutAttempts()).isEqualTo(1);
        assertThat(accepted.payoutAcceptedAt()).isNotNull();
        assertThat(accepted.status()).isEqualTo(WithdrawalStatus.PENDING);
        // CO12: the next step is the settlement deadline.
        var deadline = accepted.payoutAcceptedAt().plus(Duration.ofHours(24));
        assertThat(accepted.nextAttemptAt()).isEqualTo(deadline);
        assertThat(timer.scheduled(id)).containsExactly(deadline);
    }

    @Test
    @DisplayName("CO10: a rejected or replayed withdrawal requests no payout")
    void nothingToRequest() throws Exception {
        var customer = customer("5.00");
        var key = "key-" + UUID.randomUUID();
        var body = request(customer, key, "5.00").andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));
        timer.forget(id);

        request(customer, key, "5.00").andExpect(status().isAccepted());
        request(customer, "key-" + UUID.randomUUID(), "1.00").andExpect(status().isUnprocessableContent());

        assertThat(timer.scheduled(id)).isEmpty();
        assertThat(jdbc.queryForObject(
                        "select count(*) from withdrawals where wallet_id = ?", Long.class, customer.walletId()))
                .isEqualTo(1);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("CO11, CO1: a failed request is scheduled again with backoff; the destination is never logged")
    void retriesFailedRequest(CapturedOutput output) throws Exception {
        var id = withdrawal("10.00");
        provider.fail(id);

        var beforeFailure = Instant.now();
        timer.run(id);

        var failed = withdrawals.findById(id).orElseThrow();
        assertThat(provider.calls(id)).isEqualTo(1);
        assertThat(failed.payoutState()).isEqualTo(PayoutState.TO_REQUEST);
        assertThat(failed.payoutAttempts()).isEqualTo(1);
        assertThat(failed.nextAttemptAt())
                .isAfterOrEqualTo(beforeFailure.plusMillis(500))
                .isBefore(Instant.now().plusSeconds(1));
        assertThat(timer.scheduled(id)).containsExactly(failed.nextAttemptAt());

        dispatcher.advance(id);
        assertThat(provider.calls(id)).as("not due yet").isEqualTo(1);

        makeDue(id);
        timer.run(id);
        assertThat(provider.calls(id)).isEqualTo(2);
        assertThat(withdrawals.findById(id).orElseThrow().payoutAttempts()).isEqualTo(2);
        assertThat(timer.scheduled(id)).hasSize(1);

        provider.recover(id);
        makeDue(id);
        timer.run(id);
        var accepted = withdrawals.findById(id).orElseThrow();
        assertThat(accepted.payoutState()).isEqualTo(PayoutState.REQUESTED);
        assertThat(accepted.payoutAttempts()).isEqualTo(3);
        assertThat(timer.scheduled(id)).containsExactly(accepted.nextAttemptAt());
        assertThat(output).contains("Payout request failed").doesNotContain("CBU-SECRET-");
    }

    @Test
    @DisplayName("CO11, CO12: after the retry window the request stops and the payout has to be cancelled")
    void stopsAfterRetryWindow() throws Exception {
        var id = withdrawal("10.00");
        provider.fail(id);
        jdbc.update(
                "update withdrawals set created_at = now() - interval '6 hours' + interval '2 seconds' where id = ?",
                id);
        timer.run(id);
        assertThat(withdrawals.findById(id).orElseThrow().payoutState()).isEqualTo(PayoutState.TO_REQUEST);

        jdbc.update("update withdrawals set created_at = now() - interval '6 hours' where id = ?", id);
        makeDue(id);
        timer.run(id);

        var undelivered = withdrawals.findById(id).orElseThrow();
        assertThat(undelivered.payoutState()).isEqualTo(PayoutState.CANCELLATION_REQUESTED);
        assertThat(undelivered.payoutAttempts()).isEqualTo(2);
        assertThat(undelivered.status()).as("money stays in transit").isEqualTo(WithdrawalStatus.PENDING);
        assertThat(provider.calls(id)).isEqualTo(2);
        // The cancellation is asked at once (CO12); PayoutReconciliationTest covers what follows.
        assertThat(timer.scheduled(id)).containsExactly(undelivered.nextAttemptAt());
    }

    @Test
    @DisplayName("CO11, CO12: pending payout steps are scheduled again when the application starts")
    void resumesAfterRestart() throws Exception {
        var due = withdrawal("10.00");
        var later = withdrawal("10.00");
        provider.fail(later);
        timer.run(later);
        var retryAt = withdrawals.findById(later).orElseThrow().nextAttemptAt();
        var accepted = withdrawal("10.00");
        timer.run(accepted);
        // A restart loses every timer kept in memory.
        timer.forget(due);
        timer.forget(later);
        timer.forget(accepted);

        dispatcher.resumePending();

        assertThat(timer.scheduled(due)).hasSize(1);
        assertThat(timer.scheduled(later)).containsExactly(retryAt);
        assertThat(timer.scheduled(accepted))
                .containsExactly(withdrawals.findById(accepted).orElseThrow().nextAttemptAt());
        timer.run(due);
        assertThat(withdrawals.findById(due).orElseThrow().payoutState()).isEqualTo(PayoutState.REQUESTED);
    }

    @Test
    @DisplayName("CO10: instances running the same step at the same time request the payout only once")
    void concurrentAttempts() throws Exception {
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 30; i++) {
            ids.add(withdrawal("1.00"));
        }
        var attempts = new ArrayList<Callable<Void>>();
        for (var id : ids) {
            for (int i = 0; i < 4; i++) {
                attempts.add(() -> {
                    dispatcher.advance(id);
                    return null;
                });
            }
        }

        try (var pool = Executors.newFixedThreadPool(16)) {
            for (var result : pool.invokeAll(attempts)) {
                result.get();
            }
        }

        assertThat(ids).allSatisfy(id -> {
            assertThat(provider.calls(id)).isEqualTo(1);
            assertThat(withdrawals.findById(id).orElseThrow().payoutState()).isEqualTo(PayoutState.REQUESTED);
        });
    }

    private void makeDue(UUID id) {
        jdbc.update("update withdrawals set next_attempt_at = now() - interval '1 second' where id = ?", id);
    }

    private record Customer(String token, UUID walletId) {}

    private Customer customer(String balance) {
        var registration =
                registrationService.registerCustomer("payout-" + UUID.randomUUID() + "@example.com", "secret-pass");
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
        return new Customer(token, wallet.id());
    }

    private ResultActions request(Customer customer, String key, String amount) throws Exception {
        return mockMvc.perform(post("/api/v1/wallets/" + customer.walletId() + "/withdrawals")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + customer.token())
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"amount": "%s", "destination": "CBU-SECRET-%s"}
                        """.formatted(amount, customer.walletId())));
    }

    private UUID withdrawal(String amount) throws Exception {
        var body = request(customer(amount), "key-" + UUID.randomUUID(), amount)
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }
}
