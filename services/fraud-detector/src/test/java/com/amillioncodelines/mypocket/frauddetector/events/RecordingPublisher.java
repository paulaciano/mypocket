package com.amillioncodelines.mypocket.frauddetector.events;

import com.amillioncodelines.mypocket.frauddetector.rate.Burst;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class RecordingPublisher implements AlertPublisher {

    record Published(UUID transferEventId, Burst burst) {}

    final List<Published> published = new ArrayList<>();
    int failuresLeft;

    @Override
    public void publish(UUID transferEventId, Burst burst) {
        if (failuresLeft > 0) {
            failuresLeft--;
            throw new AlertNotPublishedException(
                    "Kafka did not acknowledge the alert", new IllegalStateException("broker unreachable"));
        }
        published.add(new Published(transferEventId, burst));
    }

    List<Burst> bursts() {
        return published.stream().map(Published::burst).toList();
    }
}
