package com.amillioncodelines.mypocket.walletcore.events.application;

import java.util.UUID;

public interface EventPublisher {

    /** Creates the topics if they do not exist yet; throws if Kafka is unreachable. */
    void ensureTopics();

    /** Returns once the broker acknowledged the message; throws if it did not. */
    void publish(String topic, UUID key, String message);
}
