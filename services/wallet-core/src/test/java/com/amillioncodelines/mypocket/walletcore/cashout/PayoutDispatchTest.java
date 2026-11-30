package com.amillioncodelines.mypocket.walletcore.cashout;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amillioncodelines.mypocket.walletcore.FakePayoutProvider;
import com.amillioncodelines.mypocket.walletcore.IntegrationTest;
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
    TransactionTemplate tx;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @DisplayName("CO10: a requested withdrawal is sent to the provider in the background, once, with its id")
    void requestsPayout() throws Exception {
        var id = withdrawal("10.00");
        var before = withdrawals.findById(id).orElseThrow();
        assertThat(before.payoutState()).isEqualTo(PayoutState.TO_REQUEST);
        assertThat(provider.calls(id)).isZero();

        dispatchAll();
        dispatchAll();

        var after = withdrawals.findById(id).orElseThrow();
        assertThat(provider.calls(id)).isEqualTo(1);
        assertThat(after.payoutState()).isEqualTo(PayoutState.REQUESTED);
        assertThat(after.payoutAttempts()).isEqualTo(1);
        assertThat(after.payoutAcceptedAt()).isNotNull();
        assertThat(after.nextAttemptAt()).isNull();
        assertThat(after.status()).isEqualTo(WithdrawalStatus.PENDING);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("CO11, CO1: a failed request is retried later with backoff, and the destination is never logged")
    void retriesFailedRequest(CapturedOutput output) throws Exception {
        var id = withdrawal("10.00");
        provider.fail(id);

        var beforeFailure = Instant.now();
        dispatchAll();

        var failed = withdrawals.findById(id).orElseThrow();
        assertThat(provider.calls(id)).isEqualTo(1);
        assertThat(failed.payoutState()).isEqualTo(PayoutState.TO_REQUEST);
        assertThat(failed.payoutAttempts()).isEqualTo(1);
        assertThat(failed.nextAttemptAt())
                .isAfterOrEqualTo(beforeFailure.plusMillis(500))
                .isBefore(Instant.now().plusSeconds(1));

        dispatchAll();
        assertThat(provider.calls(id)).as("not due yet").isEqualTo(1);

        makeDue(id);
        dispatchAll();
        assertThat(provider.calls(id)).isEqualTo(2);
        assertThat(withdrawals.findById(id).orElseThrow().payoutAttempts()).isEqualTo(2);

        provider.recover(id);
        makeDue(id);
        dispatchAll();
        var accepted = withdrawals.findById(id).orElseThrow();
        assertThat(accepted.payoutState()).isEqualTo(PayoutState.REQUESTED);
        assertThat(accepted.payoutAttempts()).isEqualTo(3);
        assertThat(output).contains("Payout request failed").doesNotContain("CBU-SECRET-" + id);
    }

    @Test
    @DisplayName("CO11, CO12: after the retry window the request stops and the payout has to be cancelled")
    void stopsAfterRetryWindow() throws Exception {
        var id = withdrawal("10.00");
        provider.fail(id);
        jdbc.update(
                "update withdrawals set created_at = now() - interval '6 hours' + interval '2 seconds' where id = ?",
                id);
        dispatchAll();
        assertThat(withdrawals.findById(id).orElseThrow().payoutState()).isEqualTo(PayoutState.TO_REQUEST);

        jdbc.update("update withdrawals set created_at = now() - interval '6 hours' where id = ?", id);
        makeDue(id);
        dispatchAll();

        var undelivered = withdrawals.findById(id).orElseThrow();
        assertThat(undelivered.payoutState()).isEqualTo(PayoutState.CANCELLATION_REQUESTED);
        assertThat(undelivered.payoutAttempts()).isEqualTo(2);
        assertThat(undelivered.status()).as("money stays in transit").isEqualTo(WithdrawalStatus.PENDING);
        dispatchAll();
        assertThat(provider.calls(id)).isEqualTo(2);
    }

    @Test
    @DisplayName("CO10: dispatchers running at the same time never request the same payout twice")
    void concurrentDispatchers() throws Exception {
        var ids = new ArrayList<UUID>();
        for (int i = 0; i < 30; i++) {
            ids.add(withdrawal("1.00"));
        }
        var runs = new ArrayList<Callable<Integer>>();
        for (int i = 0; i < 4; i++) {
            runs.add(dispatcher::dispatchDue);
        }

        try (var pool = Executors.newFixedThreadPool(4)) {
            for (var result : pool.invokeAll(runs)) {
                result.get();
            }
        }
        dispatchAll();

        assertThat(ids).allSatisfy(id -> {
            assertThat(provider.calls(id)).isEqualTo(1);
            assertThat(withdrawals.findById(id).orElseThrow().payoutState()).isEqualTo(PayoutState.REQUESTED);
        });
    }

    private void dispatchAll() {
        while (dispatcher.dispatchDue() > 0) {
            // Other test classes may have left due withdrawals; keep going until none is due.
        }
    }

    private void makeDue(UUID id) {
        jdbc.update("update withdrawals set next_attempt_at = now() - interval '1 second' where id = ?", id);
    }

    private UUID withdrawal(String amount) throws Exception {
        var registration =
                registrationService.registerCustomer("payout-" + UUID.randomUUID() + "@example.com", "secret-pass");
        var wallet = registration.wallets().stream()
                .filter(w -> w.currency() == Currency.ARS)
                .findFirst()
                .orElseThrow();
        tx.executeWithoutResult(status -> ledger.move(
                TransactionType.CASH_IN,
                Money.of(amount, Currency.ARS),
                null,
                systemWallets.id(SystemPurpose.EXTERNAL, Currency.ARS),
                wallet.id()));
        var token =
                loginService.login(registration.user().email(), "secret-pass").value();
        var body = mockMvc.perform(post("/api/v1/wallets/" + wallet.id() + "/withdrawals")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", "key-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"amount": "%s", "destination": "CBU-SECRET-%s"}
                                """.formatted(amount, wallet.id())))
                .andExpect(status().isAccepted())
                .andReturn()
                .getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }
}
