package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.RetryBackoff;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.Withdrawal;
import com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.WithdrawalRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Requests the payout of withdrawals from the provider in the background (CO10–CO12, ADR-0011). */
@Service
@EnableConfigurationProperties(PayoutProperties.class)
public class PayoutDispatcher {

    private static final Logger log = LoggerFactory.getLogger(PayoutDispatcher.class);
    private static final int MAX_PER_RUN = 100;

    private final WithdrawalRepository withdrawals;
    private final PayoutProvider provider;
    private final TransactionTemplate transactions;
    private final PayoutProperties properties;
    private final RetryBackoff backoff;
    private final Clock clock;

    PayoutDispatcher(
            WithdrawalRepository withdrawals,
            PayoutProvider provider,
            PlatformTransactionManager transactionManager,
            PayoutProperties properties,
            Clock clock) {
        this.withdrawals = withdrawals;
        this.provider = provider;
        this.transactions = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.backoff = new RetryBackoff(
                properties.initialDelay(),
                properties.maxDelay(),
                () -> ThreadLocalRandom.current().nextDouble());
        this.clock = clock;
    }

    /** Sends the payout requests that are due, one transaction each; returns how many it handled. */
    public int dispatchDue() {
        var handled = 0;
        while (handled < MAX_PER_RUN && Boolean.TRUE.equals(transactions.execute(status -> dispatchNext()))) {
            handled++;
        }
        return handled;
    }

    private boolean dispatchNext() {
        var due = withdrawals.lockDuePayoutRequest(now());
        if (due.isEmpty()) {
            return false;
        }
        var withdrawal = due.get();
        // The row stays locked during the call, so a settlement or another dispatcher waits for its outcome.
        if (requested(withdrawal)) {
            withdrawal.payoutAccepted(now());
            log.info("Payout accepted: withdrawalId={}, attempts={}", withdrawal.id(), withdrawal.payoutAttempts());
            return true;
        }
        var now = now();
        var nextAttempt = now.plus(backoff.delayAfter(withdrawal.payoutAttempts() + 1));
        if (nextAttempt.isAfter(withdrawal.createdAt().plus(properties.retryWindow()))) {
            withdrawal.payoutUndelivered(now);
            log.error(
                    "Payout request not delivered within its retry window, cancellation needed: withdrawalId={}, attempts={}",
                    withdrawal.id(),
                    withdrawal.payoutAttempts());
        } else {
            withdrawal.payoutFailed(nextAttempt);
            log.warn(
                    "Payout request failed, retrying at {}: withdrawalId={}, attempts={}",
                    nextAttempt,
                    withdrawal.id(),
                    withdrawal.payoutAttempts());
        }
        return true;
    }

    private boolean requested(Withdrawal withdrawal) {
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
