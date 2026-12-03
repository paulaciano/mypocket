package com.amillioncodelines.mypocket.walletcore.wallet.api;

import com.amillioncodelines.mypocket.walletcore.shared.domain.Currency;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.Wallet;
import com.amillioncodelines.mypocket.walletcore.wallet.domain.WalletStatus;
import java.time.Instant;
import java.util.UUID;

record AdminWalletResponse(
        UUID id,
        String accountNumber,
        UUID ownerId,
        Currency currency,
        WalletStatus status,
        String balance,
        Instant createdAt) {

    static AdminWalletResponse from(Wallet wallet) {
        return new AdminWalletResponse(
                wallet.id(),
                wallet.accountNumber(),
                wallet.ownerId(),
                wallet.currency(),
                wallet.status(),
                wallet.balance().toPlainString(),
                wallet.createdAt());
    }
}
