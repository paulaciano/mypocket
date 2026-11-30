package com.amillioncodelines.mypocket.walletcore.cashout.application;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/** Runs the payout dispatcher periodically. Tests switch it off and run the dispatcher themselves. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "mypocket.payout.dispatcher-enabled", havingValue = "true", matchIfMissing = true)
class PayoutSchedule {

    private final PayoutDispatcher dispatcher;

    PayoutSchedule(PayoutDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @Scheduled(fixedDelayString = "${mypocket.payout.poll-interval}")
    void dispatch() {
        dispatcher.dispatchDue();
    }
}
