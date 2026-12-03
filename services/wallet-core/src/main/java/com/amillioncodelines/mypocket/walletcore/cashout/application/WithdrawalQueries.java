package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.cashout.infrastructure.WithdrawalRepository;
import com.amillioncodelines.mypocket.walletcore.wallet.infrastructure.WalletRepository;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WithdrawalQueries {

    private final WithdrawalRepository withdrawals;
    private final WalletRepository wallets;

    WithdrawalQueries(WithdrawalRepository withdrawals, WalletRepository wallets) {
        this.withdrawals = withdrawals;
        this.wallets = wallets;
    }

    /**
     * Only the owner of the wallet sees a withdrawal, and only while the wallet is open; anyone else is told it
     * does not exist (S4, CO1, W10).
     */
    @Transactional(readOnly = true)
    public WithdrawalView withdrawalOf(UUID userId, UUID withdrawalId) {
        var withdrawal = withdrawals
                .findById(withdrawalId)
                .filter(w ->
                        wallets.findOpenByIdAndOwnerId(w.walletId(), userId).isPresent())
                .orElseThrow(WithdrawalNotFoundException::new);
        return WithdrawalView.of(withdrawal);
    }
}
