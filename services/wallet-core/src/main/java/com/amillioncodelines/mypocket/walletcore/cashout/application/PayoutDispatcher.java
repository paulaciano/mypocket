package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.RetryBackoff;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.Withdrawal;
import com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.WithdrawalRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Requests the payout of withdrawals from the provider (CO10–CO12, ADR-0011): right after the withdrawal commits,
 * and again at each stored retry time. Nothing polls; every step is a one-off timer.
 */
@Service
@EnableConfigurationProperties(PayoutProperties.class)
public class PayoutDispatcher {

    private static final Logger log = LoggerFactory.getLogger(PayoutDispatcher.class);

    private final WithdrawalRepository withdrawals;
    private final PayoutProvider provider;
    private final PayoutTimer timer;
    private final TransactionTemplate transactions;
    private final PayoutProperties properties;
    private final RetryBackoff backoff;
    private final Clock clock;

    PayoutDispatcher(
            WithdrawalRepository withdrawals,
            PayoutProvider provider,
            PayoutTimer timer,
            PlatformTransactionManager transactionManager,
            PayoutProperties properties,
            Clock clock) {
        this.withdrawals = withdrawals;
        this.provider = provider;
        this.timer = timer;
        this.transactions = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.backoff = new RetryBackoff(
                properties.initialDelay(),
                properties.maxDelay(),
                () -> ThreadLocalRandom.current().nextDouble());
        this.clock = clock;
    }

    /** CO10: only once the withdrawal is committed; a rolled back or replayed request sends nothing. */
    @TransactionalEventListener
    void onWithdrawalRequested(WithdrawalRequested event) {
        schedule(event.withdrawalId(), event.payoutDueAt());
    }

    /** Timers live in memory: after a restart, the pending requests stored with the withdrawals are set again. */
    @EventListener(ApplicationReadyEvent.class)
    public void resumePending() {
        var pending = withdrawals.pendingPayoutRequests();
        pending.forEach(step -> schedule(step.withdrawalId(), step.dueAt()));
        if (!pending.isEmpty()) {
            log.info("Payout requests resumed: {}", pending.size());
        }
    }

    /**
     * Sends the payout request of the withdrawal if it is still due. Does nothing if another instance is handling
     * it, or if it was already accepted or rescheduled.
     */
    public void attempt(UUID withdrawalId) {
        Optional<Instant> nextAttempt;
        try {
            nextAttempt = transactions.execute(status ->
                    withdrawals.lockDuePayoutRequest(withdrawalId, now()).flatMap(this::request));
        } catch (RuntimeException e) {
            // For example the database is unreachable: nothing was stored, so the timer is the only trace left.
            var retryAt = now().plus(properties.maxDelay());
            log.error("Payout step failed, trying again at {}: withdrawalId={}", retryAt, withdrawalId, e);
            schedule(withdrawalId, retryAt);
            return;
        }
        if (nextAttempt != null) {
            nextAttempt.ifPresent(at -> schedule(withdrawalId, at));
        }
    }

    private void schedule(UUID withdrawalId, Instant at) {
        timer.schedule(withdrawalId, at, () -> attempt(withdrawalId));
    }

    /** Returns the time of the retry, if there is one. */
    private Optional<Instant> request(Withdrawal withdrawal) {
        // The row stays locked during the call, so a settlement or another instance waits for its outcome.
        if (accepted(withdrawal)) {
            withdrawal.payoutAccepted(now());
            log.info("Payout accepted: withdrawalId={}, attempts={}", withdrawal.id(), withdrawal.payoutAttempts());
            return Optional.empty();
        }
        var now = now();
        var nextAttempt =
                now.plus(backoff.delayAfter(withdrawal.payoutAttempts() + 1)).truncatedTo(ChronoUnit.MICROS);
        if (nextAttempt.isAfter(withdrawal.createdAt().plus(properties.retryWindow()))) {
            withdrawal.payoutUndelivered(now);
            log.error(
                    "Payout request not delivered within its retry window, cancellation needed: withdrawalId={}, attempts={}",
                    withdrawal.id(),
                    withdrawal.payoutAttempts());
            return Optional.empty();
        }
        withdrawal.payoutFailed(nextAttempt);
        log.warn(
                "Payout request failed, retrying at {}: withdrawalId={}, attempts={}",
                nextAttempt,
                withdrawal.id(),
                withdrawal.payoutAttempts());
        return Optional.of(nextAttempt);
    }

    private boolean accepted(Withdrawal withdrawal) {
        try {
            provider.requestPayout(
                    new PayoutProvider.PayoutRequest(withdrawal.id(), withdrawal.money(), withdrawal.destination()));
            return true;
        } catch (RuntimeException e) {
            // Logged without the message: a provider error could echo the destination (CO1).
            log.warn(
                    "Payout request error: withdrawalId={}, error={}",
                    withdrawal.id(),
                    e.getClass().getName());
            return false;
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
