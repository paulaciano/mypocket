package com.amillioncodelines.mypocket.frauddetector.events;

import com.amillioncodelines.mypocket.frauddetector.rate.TransferRateProperties;
import com.amillioncodelines.mypocket.frauddetector.rate.TransferRateWindows;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(TransferRateProperties.class)
class EventsConfiguration {

    private static final long FIRST_RETRY_MILLIS = 1_000;
    private static final long MAX_RETRY_MILLIS = 60_000;

    @Bean
    TransferEvents transferEvents(TransferRateProperties rate, AlertPublisher alerts, JsonMapper json, Clock clock) {
        return new TransferEvents(new TransferRateWindows(rate.maxTransfers(), clock), alerts, json);
    }

    /** An event whose alert cannot be published is retried, with no limit, before the next one is read. */
    @Bean
    DefaultErrorHandler retryUntilPublished() {
        var backOff = new ExponentialBackOff(FIRST_RETRY_MILLIS, 2);
        backOff.setMaxInterval(MAX_RETRY_MILLIS);
        return new DefaultErrorHandler(backOff);
    }
}
