package com.amillioncodelines.mypocket.walletcore.events.application;

import java.util.UUID;

public interface EventPublisher {

    /** Returns once the broker acknowledged the message; throws if it did not. */
    void publish(String topic, UUID key, String message);
}
