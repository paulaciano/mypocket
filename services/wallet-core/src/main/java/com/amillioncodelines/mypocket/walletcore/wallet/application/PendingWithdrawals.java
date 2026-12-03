package com.amillioncodelines.mypocket.walletcore.wallet.application;

import java.util.UUID;

/** Whether a wallet has withdrawals in progress (W8). Implemented by the cash-out module. */
public interface PendingWithdrawals {

    boolean existFor(UUID walletId);
}
