package com.amillioncodelines.mypocket.walletcore.wallet.domain;

public enum WalletStatus {
    ACTIVE,
    DEBIT_BLOCKED,
    FROZEN,
    CLOSED;

    /** W3: outgoing transfers and withdrawal requests. */
    public boolean canSend() {
        return this == ACTIVE;
    }

    /** W6: {@code ACTIVE} < {@code DEBIT_BLOCKED} < {@code FROZEN}, in declaration order. */
    public boolean isMoreRestrictiveThan(WalletStatus other) {
        return compareTo(other) > 0;
    }

    /** W3: cash-ins and incoming transfers. */
    public boolean canReceive() {
        return this == ACTIVE || this == DEBIT_BLOCKED;
    }
}
