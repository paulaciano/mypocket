package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutProvider;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** The provider's payout API is simulated: it accepts every payout and confirms every cancellation (ADR-0011). */
@Component
class SimulatedPayoutProvider implements PayoutProvider {

    private static final Logger log = LoggerFactory.getLogger(SimulatedPayoutProvider.class);

    @Override
    public void requestPayout(PayoutRequest request) {
        // CO1: the destination is not logged.
        log.info("Simulated provider accepted payout: withdrawalId={}", request.withdrawalId());
    }

    @Override
    public Cancellation cancelPayout(UUID withdrawalId) {
        log.info("Simulated provider cancelled payout: withdrawalId={}", withdrawalId);
        return new Cancellation(Cancellation.Answer.CANCELLED, "SIM-CANCEL-" + withdrawalId);
    }
}
