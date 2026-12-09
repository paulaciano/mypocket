package com.amillioncodelines.mypocket.frauddetector.events;

import com.amillioncodelines.mypocket.frauddetector.rate.Burst;
import com.amillioncodelines.mypocket.frauddetector.rate.TransferRateWindows;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Publishes {@code FraudAlertTriggered} (E4), keyed by the wallet, in the contract of the API design. */
@Component
class KafkaAlertPublisher implements AlertPublisher {

    static final String TYPE = "FraudAlertTriggered";
    static final String RULE = "TRANSFER_RATE";
    private static final int VERSION = 1;
    private static final long ACK_TIMEOUT_SECONDS = 15;

    private final KafkaTemplate<String, String> kafka;
    private final JsonMapper json;

    KafkaAlertPublisher(KafkaTemplate<String, String> kafka, JsonMapper json) {
        this.kafka = kafka;
        this.json = json;
    }

    @Override
    public void publish(UUID transferEventId, Burst burst) {
        try {
            kafka.send(KafkaTopics.FRAUD_ALERTS, burst.walletId().toString(), alert(transferEventId, burst))
                    .get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AlertNotPublishedException("Interrupted while publishing", ex);
        } catch (ExecutionException | TimeoutException ex) {
            throw new AlertNotPublishedException("Kafka did not acknowledge the alert", ex);
        }
    }

    String alert(UUID transferEventId, Burst burst) {
        var envelope = json.createObjectNode();
        envelope.put("eventId", alertId(transferEventId).toString());
        envelope.put("type", TYPE);
        envelope.put("version", VERSION);
        envelope.put("occurredAt", burst.at().toString());
        var payload = envelope.putObject("payload");
        payload.put("walletId", burst.walletId().toString());
        payload.put("requestedStatus", "DEBIT_BLOCKED");
        payload.put("rule", RULE);
        payload.put("detail", detail(burst));
        return json.writeValueAsString(envelope);
    }

    /**
     * Derived from the transfer that raised the alert, so publishing it again after a failed attempt that did reach
     * Kafka repeats the same event id, and wallet-core ignores the repeat (E2).
     */
    static UUID alertId(UUID transferEventId) {
        return UUID.nameUUIDFromBytes((TYPE + ":" + transferEventId).getBytes(StandardCharsets.UTF_8));
    }

    static String detail(Burst burst) {
        return "%d transfers in %d s".formatted(burst.transfers(), TransferRateWindows.WINDOW.toSeconds());
    }
}
