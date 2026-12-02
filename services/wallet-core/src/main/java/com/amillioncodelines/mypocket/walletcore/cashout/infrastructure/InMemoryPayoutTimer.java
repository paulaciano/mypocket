package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import com.amillioncodelines.mypocket.walletcore.cashout.application.PayoutTimer;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.SimpleAsyncTaskScheduler;
import org.springframework.stereotype.Component;

/**
 * One-off timers kept in memory. Losing them on a restart is fine: every step is also stored with the withdrawal
 * and scheduled again at startup (ADR-0011).
 */
@Component
class InMemoryPayoutTimer implements PayoutTimer, DisposableBean {

    private final SimpleAsyncTaskScheduler scheduler = new SimpleAsyncTaskScheduler();

    /** The latest step of each withdrawal; an older timer that is no longer the latest does nothing. */
    private final Map<UUID, Object> latest = new ConcurrentHashMap<>();

    InMemoryPayoutTimer() {
        // Each step runs in its own virtual thread, so a slow provider call never delays other timers.
        scheduler.setVirtualThreads(true);
        scheduler.setThreadNamePrefix("payout-");
    }

    @Override
    public void schedule(UUID withdrawalId, Instant at, Runnable step) {
        var token = new Object();
        latest.put(withdrawalId, token);
        scheduler.schedule(
                () -> {
                    if (latest.remove(withdrawalId, token)) {
                        step.run();
                    }
                },
                at);
    }

    @Override
    public void destroy() {
        scheduler.close();
    }
}
