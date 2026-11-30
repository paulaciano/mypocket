package com.amillioncodelines.mypocket.walletcore.cashout.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * CO11: a failed payout request is retried after {@code initialDelay}, doubling up to {@code maxDelay}, while the
 * withdrawal is younger than {@code retryWindow}. Due requests are looked for every {@code pollInterval}.
 */
@ConfigurationProperties("mypocket.payout")
public record PayoutProperties(Duration initialDelay, Duration maxDelay, Duration retryWindow, Duration pollInterval) {}
