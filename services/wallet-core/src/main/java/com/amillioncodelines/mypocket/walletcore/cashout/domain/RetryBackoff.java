package com.amillioncodelines.mypocket.walletcore.cashout.domain;

import java.time.Duration;
import java.util.function.DoubleSupplier;

/**
 * CO11: exponential backoff with jitter. The base delay doubles from {@code initial} up to {@code max}; the actual
 * delay is a random point in the upper half of the base, so retries of many withdrawals that failed together spread
 * out instead of hitting the provider at the same moment.
 */
public final class RetryBackoff {

    private final Duration initial;
    private final Duration max;
    private final DoubleSupplier random;

    /** @param random values in [0, 1) */
    public RetryBackoff(Duration initial, Duration max, DoubleSupplier random) {
        this.initial = initial;
        this.max = max;
        this.random = random;
    }

    /** The delay before the retry that follows failed attempt number {@code attempt} (1 for the first). */
    public Duration delayAfter(int attempt) {
        var base = max;
        // Past 2^30 the doubling has long reached any sensible max; this also avoids overflow.
        if (attempt <= 31) {
            var doubled = initial.multipliedBy(1L << (attempt - 1));
            if (doubled.compareTo(max) < 0) {
                base = doubled;
            }
        }
        var half = base.dividedBy(2);
        return half.plus(Duration.ofNanos((long) (half.toNanos() * random.getAsDouble())));
    }
}
