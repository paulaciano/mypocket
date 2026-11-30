package com.amillioncodelines.mypocket.walletcore.cashout.domain;

/** CO6: what the provider reports about a payout. */
public enum SettlementOutcome {
    COMPLETED,
    FAILED;

    public WithdrawalStatus status() {
        return WithdrawalStatus.valueOf(name());
    }
}
