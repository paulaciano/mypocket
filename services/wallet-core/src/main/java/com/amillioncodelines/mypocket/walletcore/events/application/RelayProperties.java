package com.amillioncodelines.mypocket.walletcore.events.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("mypocket.events.relay")
public record RelayProperties(Duration initialDelay, Duration maxDelay, Duration busyRetry, int batchSize) {}
