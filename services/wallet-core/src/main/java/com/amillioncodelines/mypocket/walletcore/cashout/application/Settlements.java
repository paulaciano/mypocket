package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.SettlementOutcome;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.Withdrawal;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus;
import com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.WithdrawalRepository;
import com.amillioncodelines.mypocket.walletcore.ledger.application.Ledger;
import com.amillioncodelines.mypocket.walletcore.ledger.domain.TransactionType;
import com.amillioncodelines.mypocket.walletcore.wallet.application.SystemWallets;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.SystemPurpose;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies the provider's outcome of a withdrawal (CO6–CO9). */
@Service
public class Settlements {

    private static final Logger log = LoggerFactory.getLogger(Settlements.class);

    public record Result(UUID withdrawalId, WithdrawalStatus status, String reference, Instant settledAt) {

        static Result of(Withdrawal withdrawal) {
            return new Result(
                    withdrawal.id(), withdrawal.status(), withdrawal.providerReference(), withdrawal.settledAt());
        }
    }

    private final WithdrawalRepository withdrawals;
    private final Ledger ledger;
    private final SystemWallets systemWallets;
    private final Clock clock;

    Settlements(WithdrawalRepository withdrawals, Ledger ledger, SystemWallets systemWallets, Clock clock) {
        this.withdrawals = withdrawals;
        this.ledger = ledger;
        this.systemWallets = systemWallets;
        this.clock = clock;
    }

    @Transactional
    public Result settle(UUID withdrawalId, SettlementOutcome outcome, String reference) {
        var withdrawal = withdrawals.lockById(withdrawalId).orElseThrow(WithdrawalNotFoundException::new);
        if (withdrawal.status() != WithdrawalStatus.PENDING) {
            if (withdrawal.isSettledAs(outcome.status(), reference)) {
                return Result.of(withdrawal);
            }
            log.warn(
                    "Settlement rejected, withdrawal already settled: withdrawalId={}, status={}, outcome={}, reference={}",
                    withdrawalId,
                    withdrawal.status(),
                    outcome,
                    reference);
            throw new WithdrawalAlreadySettledException();
        }
        apply(withdrawal, outcome, reference);
        return Result.of(withdrawal);
    }

    /** Moves the money of a locked {@code PENDING} withdrawal for its outcome and records it (CO7). */
    public void apply(Withdrawal withdrawal, SettlementOutcome outcome, String reference) {
        var withdrawalId = withdrawal.id();
        var money = withdrawal.money();
        var inTransit = systemWallets.id(SystemPurpose.WITHDRAWALS_IN_TRANSIT, money.currency());
        // CO7, CO9: whatever the wallet status; a pending withdrawal's wallet is never closed (W8).
        if (outcome == SettlementOutcome.COMPLETED) {
            ledger.move(
                    TransactionType.WITHDRAWAL_SETTLEMENT,
                    money,
                    withdrawalId.toString(),
                    inTransit,
                    systemWallets.id(SystemPurpose.EXTERNAL, money.currency()));
        } else {
            ledger.move(
                    TransactionType.WITHDRAWAL_REVERSAL,
                    money,
                    withdrawalId.toString(),
                    inTransit,
                    withdrawal.walletId());
        }
        withdrawal.settle(outcome.status(), reference, clock.instant().truncatedTo(ChronoUnit.MICROS));
        log.info("Withdrawal settled: withdrawalId={}, outcome={}, reference={}", withdrawalId, outcome, reference);
    }
}
