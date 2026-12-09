package com.amillioncodelines.mypocket.frauddetector.events;

import static org.assertj.core.api.Assertions.assertThat;

import com.amillioncodelines.mypocket.frauddetector.MutableClock;
import com.amillioncodelines.mypocket.frauddetector.rate.Burst;
import com.amillioncodelines.mypocket.frauddetector.rate.TransferRateWindows;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.regex.Pattern;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** ADR-0002: the events the detector reads and writes follow the examples of the API design. */
class EventContractTest {

    private static final Path API_DESIGN = Path.of("../../docs/04-api.md");
    private static final Pattern JSON_BLOCK = Pattern.compile("```json\\n(.*?)```", Pattern.DOTALL);

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    @DisplayName(
            "F1, F3, E4: the documented TransferCompleted is counted, and the alert it raises is the documented one")
    void documentedEvents() throws IOException {
        var transfer = example("TransferCompleted");
        var documentedAlert = example("FraudAlertTriggered");
        var at = Instant.parse(transfer.get("occurredAt").stringValue());
        var publisher = new RecordingPublisher();
        var clock = new MutableClock(at);
        var events = new TransferEvents(new TransferRateWindows(10, clock), publisher, json, clock);

        for (var i = 10; i >= 0; i--) {
            var copy = (ObjectNode) transfer.deepCopy();
            copy.put(
                    "eventId",
                    i == 0
                            ? copy.get("eventId").stringValue()
                            : UUID.randomUUID().toString());
            copy.put("occurredAt", at.minusSeconds(i).toString());
            events.received(json.writeValueAsString(copy));
        }

        var walletId =
                UUID.fromString(transfer.get("payload").get("sourceWalletId").stringValue());
        assertThat(publisher.bursts()).containsExactly(new Burst(walletId, 11, at));
        var published = publisher.published.getFirst();
        var alert = json.readTree(
                new KafkaAlertPublisher(null, json).alert(published.transferEventId(), published.burst()));
        assertThat(fields(alert)).isEqualTo(fields(documentedAlert));
        assertThat(alert).isEqualTo(documentedAlert);
    }

    private JsonNode example(String type) throws IOException {
        var matcher = JSON_BLOCK.matcher(Files.readString(API_DESIGN));
        while (matcher.find()) {
            var node = json.readTree(matcher.group(1));
            if (node.isObject() && type.equals(node.path("type").stringValue(null))) {
                return node;
            }
        }
        throw new AssertionError("No " + type + " example in " + API_DESIGN);
    }

    private static ArrayList<String> fields(JsonNode node) {
        var names = new ArrayList<String>();
        node.properties().forEach(field -> {
            names.add(field.getKey() + ":" + field.getValue().getNodeType());
            if (field.getValue().isObject()) {
                fields(field.getValue()).forEach(inner -> names.add(field.getKey() + "." + inner));
            }
        });
        return names;
    }
}
