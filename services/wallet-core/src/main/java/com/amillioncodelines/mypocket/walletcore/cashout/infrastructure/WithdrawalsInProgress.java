package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import com.amillioncodelines.mypocket.walletcore.wallet.application.PendingWithdrawals;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class WithdrawalsInProgress implements PendingWithdrawals {

    private final WithdrawalRepository withdrawals;

    WithdrawalsInProgress(WithdrawalRepository withdrawals) {
        this.withdrawals = withdrawals;
    }

    @Override
    public boolean existFor(UUID walletId) {
        return withdrawals.existsPendingFor(walletId);
    }
}
