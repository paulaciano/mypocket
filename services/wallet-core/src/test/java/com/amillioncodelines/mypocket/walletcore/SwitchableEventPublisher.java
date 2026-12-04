package com.amillioncodelines.mypocket.walletcore;

import com.amillioncodelines.mypocket.walletcore.events.application.EventPublisher;
import com.amillioncodelines.mypocket.walletcore.events.infrastructure.KafkaEventPublisher;
import java.util.UUID;

/** Publishes to the real Kafka, unless a test makes it fail as an unreachable broker would. */
public class SwitchableEventPublisher implements EventPublisher {

    private final KafkaEventPublisher kafka;
    private volatile boolean failing;

    SwitchableEventPublisher(KafkaEventPublisher kafka) {
        this.kafka = kafka;
    }

    public void failing(boolean failing) {
        this.failing = failing;
    }

    @Override
    public void ensureTopics() {
        if (failing) {
            throw new IllegalStateException("Kafka unreachable (test)");
        }
        kafka.ensureTopics();
    }

    @Override
    public void publish(String topic, UUID key, String message) {
        if (failing) {
            throw new IllegalStateException("Kafka unreachable (test)");
        }
        kafka.publish(topic, key, message);
    }
}
