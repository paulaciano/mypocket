package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import com.amillioncodelines.mypocket.walletcore.events.application.FraudAlerts;
import com.amillioncodelines.mypocket.walletcore.events.application.RelayProperties;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.backoff.ExponentialBackOff;

@Component
public class FraudAlertListener {

    static final String ID = "fraud-alerts";

    private final FraudAlerts alerts;

    FraudAlertListener(FraudAlerts alerts) {
        this.alerts = alerts;
    }

    // Started by the relay once Kafka is reachable; the group stays the configured one, not the id.
    @KafkaListener(id = ID, topics = KafkaTopics.FRAUD_ALERTS, autoStartup = "false", idIsGroup = false)
    void received(ConsumerRecord<String, String> record) {
        alerts.received(record.value());
    }

    @Bean
    static DefaultErrorHandler fraudAlertErrorHandler(RelayProperties properties) {
        var backOff = new ExponentialBackOff(properties.initialDelay().toMillis(), 2);
        backOff.setMaxInterval(properties.maxDelay().toMillis());
        return new DefaultErrorHandler(backOff);
    }
}
