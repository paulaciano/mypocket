package com.amillioncodelines.mypocket.frauddetector.rate;

import static org.assertj.core.api.Assertions.assertThat;

import com.amillioncodelines.mypocket.frauddetector.MutableClock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TransferRateWindowsTest {

    private static final Instant START = Instant.parse("2026-12-09T12:00:00Z");

    private final MutableClock clock = new MutableClock(START);
    private final TransferRateWindows windows = new TransferRateWindows(10, clock);
    private final UUID wallet = UUID.randomUUID();

    @Test
    @DisplayName("F1: the 11th transfer within 60 seconds raises an alert, the 10th does not")
    void moreThanMaxRaisesAlert() {
        for (var i = 0; i < 10; i++) {
            assertThat(send(wallet, seconds(i))).isEmpty();
        }

        assertThat(send(wallet, seconds(10))).contains(new Burst(wallet, 11, seconds(10)));
    }

    @Test
    @DisplayName("F1: 11 transfers spread over 60 seconds or more raise no alert")
    void spreadOverMoreThanWindow() {
        for (var i = 0; i <= 10; i++) {
            assertThat(send(wallet, seconds(i * 6))).isEmpty();
        }
    }

    @Test
    @DisplayName("F1: the window follows the time of each transfer, not when the detector reads it")
    void windowFollowsTransferTime() {
        // Twelve transfers 50 s apart, read together after Kafka was down for ten minutes.
        clock.advance(Duration.ofMinutes(10));

        for (var i = 0; i < 12; i++) {
            assertThat(send(wallet, seconds(i * 50))).isEmpty();
        }
    }

    @Test
    @DisplayName("F1: an old burst read late still raises an alert")
    void lateBurstRaisesAlert() {
        clock.advance(Duration.ofHours(2));

        var bursts = sendEverySecond(wallet, 0, 11);

        assertThat(bursts).containsExactly(new Burst(wallet, 11, seconds(10)));
    }

    @Test
    @DisplayName("F1: each wallet is counted on its own")
    void walletsCountedApart() {
        var other = UUID.randomUUID();
        for (var i = 0; i < 10; i++) {
            assertThat(send(wallet, seconds(i))).isEmpty();
            assertThat(send(other, seconds(i))).isEmpty();
        }
    }

    @Test
    @DisplayName("F2: a burst of 25 transfers in 30 seconds raises one alert")
    void oneAlertPerWindow() {
        var bursts = sendEverySecond(wallet, 0, 25);

        assertThat(bursts).containsExactly(new Burst(wallet, 11, seconds(10)));
    }

    @Test
    @DisplayName("F2: a burst that goes on raises another alert 60 seconds after the previous one")
    void nextAlertAfterWindow() {
        var bursts = sendEverySecond(wallet, 0, 80);

        assertThat(bursts).extracting(Burst::at).containsExactly(seconds(10), seconds(70));
    }

    @Test
    @DisplayName("F3: the same transfer event processed twice is counted once")
    void repeatedEventCountedOnce() {
        var events = new ArrayList<UUID>();
        for (var i = 0; i < 10; i++) {
            var eventId = UUID.randomUUID();
            events.add(eventId);
            windows.record(wallet, eventId, seconds(i));
        }

        for (var eventId : events) {
            assertThat(windows.record(wallet, eventId, seconds(events.indexOf(eventId))))
                    .isEmpty();
        }
    }

    @Test
    @DisplayName("F3: a repeated event still returns the burst while its alert was not published")
    void unpublishedAlertReturnedAgain() {
        sendEverySecond(wallet, 0, 10);
        var eventId = UUID.randomUUID();

        var burst = windows.record(wallet, eventId, seconds(10));
        assertThat(burst).isPresent();
        assertThat(windows.record(wallet, eventId, seconds(10))).isEqualTo(burst);

        windows.alerted(burst.get());
        assertThat(windows.record(wallet, eventId, seconds(10))).isEmpty();
    }

    @Test
    @DisplayName("F4: a wallet that sent nothing for 60 seconds is forgotten")
    void idleWalletsForgotten() {
        send(wallet, seconds(0));
        clock.advance(Duration.ofSeconds(59));
        send(UUID.randomUUID(), seconds(59));
        assertThat(windows.wallets()).isEqualTo(2);

        clock.advance(Duration.ofSeconds(2));
        send(UUID.randomUUID(), seconds(61));

        assertThat(windows.wallets()).isEqualTo(2);
    }

    private List<Burst> sendEverySecond(UUID walletId, int from, int count) {
        var bursts = new ArrayList<Burst>();
        for (var i = from; i < from + count; i++) {
            send(walletId, seconds(i)).ifPresent(burst -> {
                bursts.add(burst);
                windows.alerted(burst);
            });
        }
        return bursts;
    }

    private Optional<Burst> send(UUID walletId, Instant at) {
        return windows.record(walletId, UUID.randomUUID(), at);
    }

    private static Instant seconds(int seconds) {
        return START.plusSeconds(seconds);
    }
}
