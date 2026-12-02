package com.amillioncodelines.mypocket.walletcore.cashout.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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

    @Test
    @DisplayName("ADR-0011: a withdrawal has one pending step; a new one replaces the previous")
    void replacesPreviousStep() throws Exception {
        var timer = new InMemoryPayoutTimer();
        try {
            var withdrawal = UUID.randomUUID();
            var replaced = new AtomicInteger();
            var latest = new CountDownLatch(1);

            timer.schedule(withdrawal, Instant.now().plusMillis(100), replaced::incrementAndGet);
            timer.schedule(withdrawal, Instant.now().plusMillis(300), latest::countDown);

            assertThat(latest.await(5, TimeUnit.SECONDS)).isTrue();
            Thread.sleep(100);
            assertThat(replaced).hasValue(0);
        } finally {
            timer.destroy();
        }
    }
}
