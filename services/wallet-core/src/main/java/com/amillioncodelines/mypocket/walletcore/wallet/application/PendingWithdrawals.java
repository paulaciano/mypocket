package com.amillioncodelines.mypocket.walletcore.wallet.application;

import java.util.UUID;

/** Implemented by cash-out, so wallet does not depend on it. */
public interface PendingWithdrawals {

    boolean existFor(UUID walletId);
}
