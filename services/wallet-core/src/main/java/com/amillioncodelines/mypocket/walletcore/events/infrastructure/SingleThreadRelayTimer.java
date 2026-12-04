package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import com.amillioncodelines.mypocket.walletcore.events.application.RelayTimer;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

@Component
class SingleThreadRelayTimer implements RelayTimer, DisposableBean {

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("event-relay").factory());

    /** The pass waiting to run; {@code null} once it started, so a trigger during a pass queues another one. */
    private ScheduledFuture<?> waiting;

    @Override
    public synchronized void runSoon(Runnable pass) {
        if (waiting == null) {
            waiting = executor.schedule(started(pass), 0, TimeUnit.MILLISECONDS);
        }
    }

    @Override
    public synchronized void runIn(Duration delay, Runnable pass) {
        if (waiting != null) {
            waiting.cancel(false);
        }
        waiting = executor.schedule(started(pass), delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    private Runnable started(Runnable pass) {
        return () -> {
            synchronized (this) {
                waiting = null;
            }
            pass.run();
        };
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
    }
}
