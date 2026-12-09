package com.amillioncodelines.mypocket.frauddetector.events;

import com.amillioncodelines.mypocket.frauddetector.rate.TransferRateWindows;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Counts each {@code TransferCompleted} of {@code wallet.transfers} and raises the alerts it calls for (F1-F5). */
public class TransferEvents {

    private static final Logger log = LoggerFactory.getLogger(TransferEvents.class);

    private static final String TYPE = "TransferCompleted";
    private static final int VERSION = 1;
    /** F5: a transfer cannot have happened later than this after the detector's own clock. */
    static final Duration MAX_CLOCK_AHEAD = Duration.ofMinutes(5);
    // Only the canonical form: UUID.fromString also accepts shortened ones like "1-1-1-1-1".
    private static final Pattern UUID_TEXT = Pattern.compile("\\p{XDigit}{8}(-\\p{XDigit}{4}){3}-\\p{XDigit}{12}");

    private final TransferRateWindows windows;
    private final AlertPublisher alerts;
    private final JsonMapper json;
    private final Clock clock;

    public TransferEvents(TransferRateWindows windows, AlertPublisher alerts, JsonMapper json, Clock clock) {
        this.windows = windows;
        this.alerts = alerts;
        this.json = json;
        this.clock = clock;
    }

    /** Throws {@link AlertNotPublishedException} if an alert could not be published, so the event is retried. */
    public void received(String message) {
        JsonNode envelope;
        try {
            envelope = message == null ? null : json.readTree(message);
        } catch (JacksonException ex) {
            envelope = null;
        }
        if (envelope == null || !envelope.isObject()) {
            log.warn("Transfer event discarded: not a JSON object");
            return;
        }
        var eventId = uuid(envelope.get("eventId"));
        if (eventId == null) {
            log.warn("Transfer event discarded: no valid eventId");
            return;
        }
        var problem = problem(envelope);
        if (problem != null) {
            log.warn("Transfer event {} discarded: {}", eventId, problem);
            return;
        }
        var walletId = uuid(envelope.get("payload").get("sourceWalletId"));
        var occurredAt = instant(envelope.get("occurredAt"));
        if (walletId == null || occurredAt == null) {
            log.warn(
                    "Transfer event {} discarded: no valid {}",
                    eventId,
                    walletId == null ? "sourceWalletId" : "occurredAt");
            return;
        }
        // One transfer dated far ahead would hide every later one of its wallet as an old repeat.
        if (occurredAt.isAfter(clock.instant().plus(MAX_CLOCK_AHEAD))) {
            log.warn("Transfer event {} discarded: occurredAt is in the future", eventId);
            return;
        }
        var burst = windows.record(walletId, eventId, occurredAt);
        if (burst.isPresent()) {
            try {
                alerts.publish(eventId, burst.get());
            } catch (AlertNotPublishedException ex) {
                log.warn(
                        "Fraud alert for transfer event {} not published, retrying: {}",
                        eventId,
                        ex.getCause() == null ? ex.getMessage() : ex.getCause().toString());
                throw ex;
            }
            windows.alerted(burst.get());
            log.info(
                    "Fraud alert {} for wallet {}: {}",
                    KafkaAlertPublisher.RULE,
                    walletId,
                    KafkaAlertPublisher.detail(burst.get()));
        }
    }

    /** F5: what makes the envelope impossible to count, or {@code null}. */
    private static String problem(JsonNode envelope) {
        if (!TYPE.equals(text(envelope.get("type")))) {
            return "not a " + TYPE;
        }
        var version = envelope.get("version");
        if (version == null || !version.isInt() || version.intValue() != VERSION) {
            return "unknown version";
        }
        var payload = envelope.get("payload");
        return payload == null || !payload.isObject() ? "no payload" : null;
    }

    private static Instant instant(JsonNode node) {
        var text = text(node);
        if (text == null) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static UUID uuid(JsonNode node) {
        var text = text(node);
        return text != null && UUID_TEXT.matcher(text).matches() ? UUID.fromString(text) : null;
    }

    /** The node's text if it is a JSON string, otherwise {@code null}, so a wrong type never throws. */
    private static String text(JsonNode node) {
        return node == null ? null : node.stringValue(null);
    }
}
