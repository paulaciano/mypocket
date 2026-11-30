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

    record PayoutRequest(UUID withdrawalId, Money money, String destination) {}
}
