package com.amillioncodelines.mypocket.frauddetector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@ActiveProfiles("test")
class FraudDetectorTest {

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    KafkaContainer container;

    @Autowired
    JsonMapper json;

    @Test
    @DisplayName("F1, F2, F5, E4: a burst read from Kafka publishes one alert for the wallet, past an unreadable event")
    void burstPublishesAlert() throws Exception {
        var wallet = UUID.randomUUID();
        var start = Instant.parse("2026-12-09T12:00:00Z");
        kafka.send("wallet.transfers", wallet.toString(), "not json").get();
        for (var i = 0; i < 15; i++) {
            kafka.send("wallet.transfers", wallet.toString(), transfer(wallet, start.plusSeconds(i)))
                    .get();
        }

        try (var consumer = alertsConsumer()) {
            var alerts = new ArrayList<JsonNode>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                alerts.addAll(poll(consumer, wallet));
                return !alerts.isEmpty();
            });
            // Wait a little for a second alert that should not come.
            alerts.addAll(poll(consumer, wallet));

            assertThat(alerts).hasSize(1);
            var alert = alerts.getFirst();
            assertThat(alert.get("type").stringValue()).isEqualTo("FraudAlertTriggered");
            assertThat(alert.get("occurredAt").stringValue())
                    .isEqualTo(start.plusSeconds(10).toString());
            assertThat(alert.get("payload").get("requestedStatus").stringValue())
                    .isEqualTo("DEBIT_BLOCKED");
            assertThat(alert.get("payload").get("rule").stringValue()).isEqualTo("TRANSFER_RATE");
            assertThat(alert.get("payload").get("detail").stringValue()).isEqualTo("11 transfers in 60 s");
        }
    }

    @Test
    @DisplayName(
            "F5: an event that cannot be counted is skipped, and the burst after it on the same partition is alerted")
    void eventThatCannotBeCountedSkipped() throws Exception {
        var wallet = UUID.randomUUID();
        var start = Instant.parse("2026-12-09T13:00:00Z");
        kafka.send(
                        "wallet.transfers",
                        wallet.toString(),
                        transfer(wallet, Instant.parse("-1000000000-01-01T00:00:00Z")))
                .get();
        for (var i = 0; i < 11; i++) {
            kafka.send("wallet.transfers", wallet.toString(), transfer(wallet, start.plusSeconds(i)))
                    .get();
        }

        try (var consumer = alertsConsumer()) {
            var alerts = new ArrayList<JsonNode>();
            await().atMost(Duration.ofSeconds(30)).until(() -> {
                alerts.addAll(poll(consumer, wallet));
                return !alerts.isEmpty();
            });
            assertThat(alerts.getFirst().get("occurredAt").stringValue())
                    .isEqualTo(start.plusSeconds(10).toString());
        }
    }

    private List<JsonNode> poll(KafkaConsumer<String, String> consumer, UUID wallet) {
        var found = new ArrayList<JsonNode>();
        for (var record : consumer.poll(Duration.ofSeconds(2))) {
            if (record.key().equals(wallet.toString())) {
                found.add(json.readTree(record.value()));
            }
        }
        return found;
    }

    KafkaConsumer<String, String> alertsConsumer() {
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

    private static String transfer(UUID wallet, Instant at) {
        return """
                {"eventId": "%s", "type": "TransferCompleted", "version": 1, "occurredAt": "%s",
                 "payload": {"transferId": "%s", "sourceWalletId": "%s", "destinationWalletId": "%s",
                             "currency": "ARS", "amount": "1.00"}}""".formatted(UUID.randomUUID(), at, UUID.randomUUID(), wallet, UUID.randomUUID());
    }
}
