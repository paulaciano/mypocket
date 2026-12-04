package com.amillioncodelines.mypocket.walletcore.events.infrastructure;

import com.amillioncodelines.mypocket.walletcore.events.application.EventPublisher;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

@Component
public class KafkaEventPublisher implements EventPublisher {

    private static final long ACK_TIMEOUT_SECONDS = 15;

    private final KafkaTemplate<String, String> kafka;
    private final KafkaAdmin admin;
    private volatile boolean topicsCreated;

    KafkaEventPublisher(KafkaTemplate<String, String> kafka, KafkaAdmin admin) {
        this.kafka = kafka;
        this.admin = admin;
    }

    // Created by the relay rather than at startup, so the application starts while Kafka is down (E5).
    @Override
    public void ensureTopics() {
        if (!topicsCreated) {
            topicsCreated = admin.initialize();
            if (!topicsCreated) {
                throw new IllegalStateException("Kafka topics could not be created");
            }
        }
    }

    @Override
    public void publish(String topic, UUID key, String message) {
        ensureTopics();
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
