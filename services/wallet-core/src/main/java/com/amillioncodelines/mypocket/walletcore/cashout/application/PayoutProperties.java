package com.amillioncodelines.mypocket.walletcore.cashout.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * CO11–CO13: a failed payout request is retried after {@code initialDelay}, doubling up to {@code maxDelay}, while
 * the withdrawal is younger than {@code retryWindow}. An accepted payout must be settled within
 * {@code settlementDeadline}; an unconfirmed cancellation is asked again after {@code cancellationRecheck}.
 */
@ConfigurationProperties("mypocket.payout")
public record PayoutProperties(
        Duration initialDelay,
        Duration maxDelay,
        Duration retryWindow,
        Duration settlementDeadline,
        Duration cancellationRecheck) {}
