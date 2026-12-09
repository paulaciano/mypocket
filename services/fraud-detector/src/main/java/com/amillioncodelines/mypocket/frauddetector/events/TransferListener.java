package com.amillioncodelines.mypocket.frauddetector.events;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
class TransferListener {

    private final TransferEvents events;

    TransferListener(TransferEvents events) {
        this.events = events;
    }

    // One consumer thread for all partitions: the windows are not shared between threads.
    @KafkaListener(topics = KafkaTopics.TRANSFERS, concurrency = "1")
    void received(ConsumerRecord<String, String> record) {
        events.received(record.value());
    }
}
