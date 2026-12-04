package com.amillioncodelines.mypocket.walletcore.events.application;

import java.util.UUID;

public interface EventPublisher {

    /** Creates the topics and starts consuming fraud alerts, if not done yet; throws while Kafka is unreachable. */
    void connect();

    /** Returns once the broker acknowledged the message; throws if it did not. */
    void publish(String topic, UUID key, String message);
}
