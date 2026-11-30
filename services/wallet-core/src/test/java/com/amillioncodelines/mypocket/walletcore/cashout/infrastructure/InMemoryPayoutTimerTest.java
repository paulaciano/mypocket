package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class InMemoryPayoutTimerTest {

    @Test
    @DisplayName("CO11: a step scheduled for later runs once its time comes, not before")
    void runsDelayedStep() throws Exception {
        var timer = new InMemoryPayoutTimer();
        try {
            var ran = new CountDownLatch(1);
            var ranAt = new AtomicReference<Instant>();
            var at = Instant.now().plus(Duration.ofMillis(300));

            timer.schedule(UUID.randomUUID(), at, () -> {
                ranAt.set(Instant.now());
                ran.countDown();
            });

            assertThat(ran.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(ranAt.get()).isAfterOrEqualTo(at);
        } finally {
            timer.destroy();
        }
    }
}
