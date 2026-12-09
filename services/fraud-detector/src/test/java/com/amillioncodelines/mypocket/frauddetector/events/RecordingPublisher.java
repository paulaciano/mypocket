package com.amillioncodelines.mypocket.frauddetector.events;

import com.amillioncodelines.mypocket.frauddetector.rate.Burst;
import java.util.ArrayList;
import java.util.List;

class RecordingPublisher implements AlertPublisher {

    final List<Burst> published = new ArrayList<>();
    int failuresLeft;

    @Override
    public void publish(Burst burst) {
        if (failuresLeft > 0) {
            failuresLeft--;
            throw new IllegalStateException("Kafka did not acknowledge the alert");
        }
        published.add(burst);
    }
}
