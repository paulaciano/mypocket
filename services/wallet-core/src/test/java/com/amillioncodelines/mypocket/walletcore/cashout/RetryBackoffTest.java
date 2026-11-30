package com.amillioncodelines.mypocket.walletcore.cashout;

import static org.assertj.core.api.Assertions.assertThat;

import com.amillioncodelines.mypocket.walletcore.cashout.domain.RetryBackoff;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RetryBackoffTest {

    private static final Duration SECOND = Duration.ofSeconds(1);
    private static final Duration TEN_MINUTES = Duration.ofMinutes(10);

    @Test
    @DisplayName("CO11: the delay doubles from 1 s and never exceeds 10 minutes")
    void doublesUpToTheMax() {
        var longest = new RetryBackoff(SECOND, TEN_MINUTES, () -> 0.999_999_999);

        assertThat(longest.delayAfter(1)).isBetween(Duration.ofMillis(999), SECOND);
        assertThat(longest.delayAfter(2)).isBetween(Duration.ofMillis(1999), Duration.ofSeconds(2));
        assertThat(longest.delayAfter(3)).isBetween(Duration.ofMillis(3999), Duration.ofSeconds(4));
        assertThat(longest.delayAfter(10)).isBetween(Duration.ofSeconds(511), Duration.ofSeconds(512));
        assertThat(longest.delayAfter(11)).isBetween(Duration.ofSeconds(599), TEN_MINUTES);
        assertThat(longest.delayAfter(1_000)).isBetween(Duration.ofSeconds(599), TEN_MINUTES);
    }

    @Test
    @DisplayName("CO11: jitter picks a delay in the upper half of the base delay")
    void jitter() {
        var shortest = new RetryBackoff(SECOND, TEN_MINUTES, () -> 0.0);
        var middle = new RetryBackoff(SECOND, TEN_MINUTES, () -> 0.5);

        assertThat(shortest.delayAfter(1)).isEqualTo(Duration.ofMillis(500));
        assertThat(middle.delayAfter(3)).isEqualTo(Duration.ofSeconds(3));
        assertThat(shortest.delayAfter(50)).isEqualTo(Duration.ofMinutes(5));
    }
}
