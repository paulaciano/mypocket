package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutProvider.Cancellation;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.RetryBackoff;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.SettlementOutcome;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.Withdrawal;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus;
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
 * Runs the payout steps of withdrawals (CO10–CO13, ADR-0011): requesting the payout right after the withdrawal
 * commits and at each stored retry time, and asking for its cancellation when it is overdue. Nothing polls; every
 * step is a one-off timer for the time stored with the withdrawal.
 */
@Service
@EnableConfigurationProperties(PayoutProperties.class)
public class PayoutDispatcher {

    private static final Logger log = LoggerFactory.getLogger(PayoutDispatcher.class);

    private final WithdrawalRepository withdrawals;
    private final PayoutProvider provider;
    private final Settlements settlements;
    private final PayoutTimer timer;
    private final TransactionTemplate transactions;
    private final PayoutProperties properties;
    private final RetryBackoff backoff;
    private final Clock clock;

    PayoutDispatcher(
            WithdrawalRepository withdrawals,
            PayoutProvider provider,
            Settlements settlements,
            PayoutTimer timer,
            PlatformTransactionManager transactionManager,
            PayoutProperties properties,
            Clock clock) {
        this.withdrawals = withdrawals;
        this.provider = provider;
        this.settlements = settlements;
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

    /** Timers live in memory: after a restart, the pending steps stored with the withdrawals are set again. */
    @EventListener(ApplicationReadyEvent.class)
    public void resumePending() {
        var pending = withdrawals.pendingSteps();
        pending.forEach(step -> schedule(step.withdrawalId(), step.dueAt()));
        if (!pending.isEmpty()) {
            log.info("Payout steps resumed: {}", pending.size());
        }
    }

    /**
     * Runs the next payout step of the withdrawal if it is due. Does nothing if another instance is running it, or if
     * the withdrawal was settled or its step rescheduled meanwhile.
     */
    public void advance(UUID withdrawalId) {
        Optional<Instant> nextStep;
        try {
            nextStep = transactions.execute(status -> {
                var due = withdrawals.lockDueStep(withdrawalId, now());
                return due.isPresent() ? step(due.get()) : stillPending(withdrawalId);
            });
        } catch (RuntimeException e) {
            // For example the database is unreachable. The step may or may not have been stored, so it is read
            // again; if even that fails, the timer is the only trace left.
            var retryAt = now().plus(properties.maxDelay());
            log.error("Payout step failed, trying again: withdrawalId={}", withdrawalId, e);
            nextStep = storedStep(withdrawalId)
                    .map(stored -> stored.isAfter(retryAt) ? stored : retryAt)
                    .or(() -> Optional.of(retryAt));
        }
        if (nextStep != null) {
            nextStep.ifPresent(at -> schedule(withdrawalId, at));
        }
    }

    /**
     * The step was not taken: it is not due yet, another instance or a settlement holds the withdrawal (and may
     * roll back), or the withdrawal is settled. Unless it is settled, it is set again for its stored time, and
     * at the earliest shortly after now, so it is never left without a timer.
     */
    private Optional<Instant> stillPending(UUID withdrawalId) {
        var soon = now().plus(properties.initialDelay());
        return withdrawals
                .findById(withdrawalId)
                .filter(withdrawal -> withdrawal.status() == WithdrawalStatus.PENDING)
                .map(Withdrawal::nextAttemptAt)
                .map(at -> at.isAfter(soon) ? at : soon);
    }

    private Optional<Instant> storedStep(UUID withdrawalId) {
        try {
            return Optional.ofNullable(transactions.execute(status -> withdrawals
                    .findById(withdrawalId)
                    .filter(withdrawal -> withdrawal.status() == WithdrawalStatus.PENDING)
                    .map(Withdrawal::nextAttemptAt)
                    .orElse(null)));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private void schedule(UUID withdrawalId, Instant at) {
        timer.schedule(withdrawalId, at, () -> advance(withdrawalId));
    }

    /**
     * Runs on the locked withdrawal; returns when its next step is due, if it has one. The row stays locked during
     * the provider call, so a settlement webhook or another instance waits for its outcome.
     */
    private Optional<Instant> step(Withdrawal withdrawal) {
        return switch (withdrawal.payoutState()) {
            case TO_REQUEST -> requestPayout(withdrawal);
            case REQUESTED -> {
                withdrawal.settlementOverdue();
                log.warn(
                        "Payout not settled in time, asking the provider to cancel it: withdrawalId={}",
                        withdrawal.id());
                yield cancelPayout(withdrawal);
            }
            case CANCELLATION_REQUESTED -> cancelPayout(withdrawal);
        };
    }

    private Optional<Instant> requestPayout(Withdrawal withdrawal) {
        if (payoutAccepted(withdrawal)) {
            var now = now();
            var deadline = now.plus(properties.settlementDeadline());
            withdrawal.payoutAccepted(now, deadline);
            log.info("Payout accepted: withdrawalId={}, attempts={}", withdrawal.id(), withdrawal.payoutAttempts());
            return Optional.of(deadline);
        }
        var now = now();
        var nextAttempt =
                now.plus(backoff.delayAfter(withdrawal.payoutAttempts() + 1)).truncatedTo(ChronoUnit.MICROS);
        if (nextAttempt.isAfter(withdrawal.createdAt().plus(properties.retryWindow()))) {
            withdrawal.payoutUndelivered(now);
            log.error(
                    "Payout request not delivered within its retry window, asking the provider to cancel it: withdrawalId={}, attempts={}",
                    withdrawal.id(),
                    withdrawal.payoutAttempts());
            return Optional.of(now);
        }
        withdrawal.payoutFailed(nextAttempt);
        log.warn(
                "Payout request failed, retrying at {}: withdrawalId={}, attempts={}",
                nextAttempt,
                withdrawal.id(),
                withdrawal.payoutAttempts());
        return Optional.of(nextAttempt);
    }

    private boolean payoutAccepted(Withdrawal withdrawal) {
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

    /** CO13: money returns to the wallet only on a confirmed cancellation. */
    private Optional<Instant> cancelPayout(Withdrawal withdrawal) {
        var cancellation = askCancellation(withdrawal);
        var answer = cancellation.map(Cancellation::answer).orElse(Cancellation.Answer.IN_PROGRESS);
        switch (answer) {
            case CANCELLED -> {
                settlements.apply(
                        withdrawal, SettlementOutcome.FAILED, cancellation.get().reference());
                return Optional.empty();
            }
            case PAID -> {
                settlements.apply(
                        withdrawal,
                        SettlementOutcome.COMPLETED,
                        cancellation.get().reference());
                return Optional.empty();
            }
            case IN_PROGRESS -> {
                var nextAsk = now().plus(properties.cancellationRecheck());
                withdrawal.cancellationPending(nextAsk);
                log.info(
                        "Payout cancellation not confirmed, asking again at {}: withdrawalId={}",
                        nextAsk,
                        withdrawal.id());
                return Optional.of(nextAsk);
            }
        }
        throw new IllegalStateException("Unknown cancellation answer " + answer);
    }

    /** Empty when the provider could not be reached; that is treated as "not confirmed yet". */
    private Optional<Cancellation> askCancellation(Withdrawal withdrawal) {
        try {
            return Optional.of(provider.cancelPayout(withdrawal.id()));
        } catch (RuntimeException e) {
            log.warn(
                    "Payout cancellation error: withdrawalId={}, error={}",
                    withdrawal.id(),
                    e.getClass().getName());
            return Optional.empty();
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
