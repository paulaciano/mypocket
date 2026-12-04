package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import com.amillioncodelines.mypocket.walletcore.events.application.EventPublisher;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class KafkaEventPublisher implements EventPublisher {

    private static final long ACK_TIMEOUT_SECONDS = 15;

    private final KafkaTemplate<String, String> kafka;
    private final KafkaAdmin admin;
    private final KafkaListenerEndpointRegistry listeners;
    private volatile boolean topicsCreated;

    KafkaEventPublisher(
            KafkaTemplate<String, String> kafka, KafkaAdmin admin, KafkaListenerEndpointRegistry listeners) {
        this.kafka = kafka;
        this.admin = admin;
        this.listeners = listeners;
    }

    // Done by the relay rather than at startup: a consumer cannot even be created while Kafka's host name does
    // not resolve, and the application has to start anyway (E5). The registry does not restart a container
    // that is not auto-started when the context is stopped and started again, so this checks every time.
    @Override
    public void connect() {
        if (!topicsCreated) {
            topicsCreated = admin.initialize();
            if (!topicsCreated) {
                throw new IllegalStateException("Kafka topics could not be created");
            }
        }
        var alerts = listeners.getListenerContainer(FraudAlertListener.ID);
        if (!alerts.isRunning()) {
            alerts.start();
        }
    }

    @Override
    public void publish(String topic, UUID key, String message) {
        try {
            kafka.send(topic, key.toString(), message).get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while publishing", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new IllegalStateException("Kafka did not acknowledge the event", ex);
        }
    }
}
