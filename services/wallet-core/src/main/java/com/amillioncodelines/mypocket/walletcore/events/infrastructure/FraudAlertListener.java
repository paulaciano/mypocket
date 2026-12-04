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

    private final FraudAlerts alerts;

    FraudAlertListener(FraudAlerts alerts) {
        this.alerts = alerts;
    }

    // The offset is committed after this returns, so an alert is never lost between Kafka and the database.
    @KafkaListener(topics = KafkaTopics.FRAUD_ALERTS)
    void received(ConsumerRecord<String, String> record) {
        alerts.received(record.value());
    }

    /**
     * An alert that could not be processed (the database is down) is retried with the relay's backoff and
     * never skipped; invalid alerts do not get here, they are discarded (E6).
     */
    @Bean
    static DefaultErrorHandler fraudAlertErrorHandler(RelayProperties properties) {
        var backOff = new ExponentialBackOff(properties.initialDelay().toMillis(), 2);
        backOff.setMaxInterval(properties.maxDelay().toMillis());
        return new DefaultErrorHandler(backOff);
    }
}
