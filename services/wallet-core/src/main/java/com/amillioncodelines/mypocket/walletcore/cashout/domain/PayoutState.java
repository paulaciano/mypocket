package com.amillioncodelines.mypocket.walletcore.cashout.domain;

/** Where the payout request of a withdrawal stands with the provider (ADR-0011). */
public enum PayoutState {
    /** Not accepted by the provider yet; requested again at the next attempt time (CO10, CO11). */
    TO_REQUEST,
    /** Accepted by the provider, which now has to settle it (CO6, CO12). */
    REQUESTED,
    /** The platform has to ask the provider to cancel it (CO12, CO13). */
    CANCELLATION_REQUESTED
}
