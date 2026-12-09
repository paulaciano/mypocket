package com.amillioncodelines.mypocket.frauddetector.events;

import com.amillioncodelines.mypocket.frauddetector.rate.Burst;

public interface AlertPublisher {

    /** Returns once Kafka acknowledged the alert; throws if it did not. */
    void publish(Burst burst);
}
