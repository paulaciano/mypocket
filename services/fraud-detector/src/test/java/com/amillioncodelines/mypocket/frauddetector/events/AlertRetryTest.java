package com.amillioncodelines.mypocket.frauddetector.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amillioncodelines.mypocket.frauddetector.TestcontainersConfiguration;
import com.amillioncodelines.mypocket.frauddetector.rate.Burst;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.kafka.KafkaContainer;

@SpringBootTest
@Import({TestcontainersConfiguration.class, AlertRetryTest.FailingPublisherConfiguration.class})
@ActiveProfiles("test")
class AlertRetryTest {

    static class FailingPublisher implements AlertPublisher {

        private final AlertPublisher kafka;
        final AtomicBoolean failing = new AtomicBoolean(true);
        final AtomicInteger failures = new AtomicInteger();

        FailingPublisher(AlertPublisher kafka) {
            this.kafka = kafka;
        }

        @Override
        public void publish(UUID transferEventId, Burst burst) {
            if (failing.get()) {
                failures.incrementAndGet();
                throw new AlertNotPublishedException("Kafka did not acknowledge the alert", null);
            }
            kafka.publish(transferEventId, burst);
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class FailingPublisherConfiguration {

        @Bean
        @Primary
        FailingPublisher failingPublisher(KafkaAlertPublisher kafka) {
            return new FailingPublisher(kafka);
        }
    }

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    KafkaContainer container;

    @Autowired
    FailingPublisher publisher;

    @Test
    @DisplayName("F3: while its alert cannot be published, the transfer is retried and its offset is not committed")
    void retriedUntilPublished() throws Exception {
        var wallet = UUID.randomUUID();
        var start = Instant.parse("2026-12-09T14:00:00Z");
        TopicPartition partition = null;
        long eleventh = -1;
        for (var i = 0; i < 11; i++) {
            var sent = kafka.send(
                            "wallet.transfers",
                            wallet.toString(),
                            TransferEventsTest.transfer(UUID.randomUUID(), wallet, start.plusSeconds(i)))
                    .get()
                    .getRecordMetadata();
            partition = new TopicPartition(sent.topic(), sent.partition());
            eleventh = sent.offset();
        }

        await().atMost(Duration.ofSeconds(30)).until(() -> publisher.failures.get() >= 2);
        assertThat(committed(partition)).isLessThanOrEqualTo(eleventh);

        publisher.failing.set(false);
        try (var consumer = alertsConsumer()) {
            var alerts = new ArrayList<String>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                consumer.poll(Duration.ofSeconds(1)).forEach(record -> {
                    if (record.key().equals(wallet.toString())) {
                        alerts.add(record.value());
                    }
                });
                return !alerts.isEmpty();
            });
            assertThat(alerts).hasSize(1);
        }
        var partitionToCheck = partition;
        var expected = eleventh + 1;
        await().atMost(Duration.ofSeconds(10)).until(() -> committed(partitionToCheck) == expected);
    }

    private long committed(TopicPartition partition) throws Exception {
        try (var admin = AdminClient.create(
                Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, container.getBootstrapServers()))) {
            var offset = admin.listConsumerGroupOffsets("fraud-detector")
                    .partitionsToOffsetAndMetadata()
                    .get()
                    .get(partition);
            return offset == null ? 0 : offset.offset();
        }
    }

    private KafkaConsumer<String, String> alertsConsumer() {
        var consumer = new KafkaConsumer<String, String>(
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                        container.getBootstrapServers(),
                        ConsumerConfig.GROUP_ID_CONFIG,
                        "test-" + UUID.randomUUID(),
                        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG,
                        "earliest"),
                new StringDeserializer(),
                new StringDeserializer());
        consumer.subscribe(List.of("fraud.alerts"));
        return consumer;
    }
}
