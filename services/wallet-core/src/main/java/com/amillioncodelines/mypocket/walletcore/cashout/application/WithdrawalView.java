package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.Withdrawal;
import com.amillioncodelines.mypocket.walletcore.cashout.domain.WithdrawalStatus;
import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import java.time.Instant;
import java.util.UUID;

/** A withdrawal as its owner sees it (also the stored idempotent response). */
public record WithdrawalView(
        UUID id,
        UUID walletId,
        Currency currency,
        String amount,
        String destination,
        WithdrawalStatus status,
        Instant createdAt,
        Instant settledAt) {

    static WithdrawalView of(Withdrawal withdrawal) {
        var money = withdrawal.money();
        return new WithdrawalView(
                withdrawal.id(),
                withdrawal.walletId(),
                money.currency(),
                money.amount().toPlainString(),
                withdrawal.destination(),
                withdrawal.status(),
                withdrawal.createdAt(),
                withdrawal.settledAt());
    }
}
