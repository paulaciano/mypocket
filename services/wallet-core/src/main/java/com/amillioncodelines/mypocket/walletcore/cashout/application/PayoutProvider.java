package com.amillioncodelines.mypocket.walletcore.cashout.application;

import com.amillioncodelines.mypocket.walletcore.shared.domain.Money;
import java.util.UUID;

/** The payment provider's payout API (ADR-0011). */
public interface PayoutProvider {

    /**
     * Asks the provider to pay out a withdrawal. The withdrawal id is the idempotency key: the provider pays it at
     * most once however many times it is asked. Returns when the provider accepts it; throws if the request failed
     * or its outcome is unknown, so it is retried.
     */
    void requestPayout(PayoutRequest request);

    /**
     * CO12, CO13: asks the provider to cancel the payout of a withdrawal. Idempotent by withdrawal id. Throws if the
     * provider could not be reached, so it is asked again later.
     */
    Cancellation cancelPayout(UUID withdrawalId);

    record PayoutRequest(UUID withdrawalId, Money money, String destination) {}

    /** What the provider answered, with its reference when the payout is settled either way. */
    record Cancellation(Answer answer, String reference) {

        public enum Answer {
            /** The provider guarantees the payout will never be made. */
            CANCELLED,
            /** Too late: the payout was made. */
            PAID,
            /** Not known yet; ask again later. */
            IN_PROGRESS
        }
    }
}
