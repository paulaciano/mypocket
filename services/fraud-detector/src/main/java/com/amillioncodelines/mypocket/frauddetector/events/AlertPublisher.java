package com.amillioncodelines.mypocket.frauddetector.events;

import com.amillioncodelines.mypocket.frauddetector.rate.Burst;
import java.util.UUID;

public interface AlertPublisher {

    /**
     * Returns once Kafka acknowledged the alert raised by the transfer event; throws
     * {@link AlertNotPublishedException} if it did not.
     */
    void publish(UUID transferEventId, Burst burst);
}
