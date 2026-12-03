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

    /** S4, CO1, W10: only through an open wallet of the caller; anyone else gets 404. */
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
