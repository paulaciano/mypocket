package com.amillioncodelines.mypocket.frauddetector.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amillioncodelines.mypocket.frauddetector.MutableClock;
import com.amillioncodelines.mypocket.frauddetector.rate.Burst;
import com.amillioncodelines.mypocket.frauddetector.rate.TransferRateWindows;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.json.JsonMapper;

@ExtendWith(OutputCaptureExtension.class)
class TransferEventsTest {

    private static final Instant START = Instant.parse("2026-12-09T12:00:00Z");
    private static final String EVENT_ID = "01a2381f-9c3e-7b51-b2a4-5f0c8d3e1a77";

    private final RecordingPublisher publisher = new RecordingPublisher();
    private final MutableClock clock = new MutableClock(START);
    private final TransferEvents events = new TransferEvents(
            new TransferRateWindows(10, clock), publisher, JsonMapper.builder().build(), clock);
    private final UUID wallet = UUID.randomUUID();

    @Test
    @DisplayName("F1, E4: the 11th transfer of a wallet within 60 seconds publishes an alert")
    void burstPublishesAlert(CapturedOutput output) {
        for (var i = 0; i < 11; i++) {
            events.received(transfer(UUID.randomUUID(), wallet, START.plusSeconds(i)));
        }

        assertThat(publisher.bursts()).containsExactly(new Burst(wallet, 11, START.plusSeconds(10)));
        assertThat(output).contains("Fraud alert TRANSFER_RATE for wallet " + wallet + ": 11 transfers in 60 s");
    }

    @Test
    @DisplayName(
            "F3: an event whose alert could not be published is retried, logged each time, and the alert published once")
    void unpublishedAlertRetried(CapturedOutput output) {
        for (var i = 0; i < 10; i++) {
            events.received(transfer(UUID.randomUUID(), wallet, START.plusSeconds(i)));
        }
        publisher.failuresLeft = 2;
        var eventId = UUID.randomUUID();
        var eleventh = transfer(eventId, wallet, START.plusSeconds(10));

        assertThatThrownBy(() -> events.received(eleventh)).isInstanceOf(AlertNotPublishedException.class);
        assertThatThrownBy(() -> events.received(eleventh)).isInstanceOf(AlertNotPublishedException.class);
        events.received(eleventh);
        events.received(eleventh);

        assertThat(publisher.published)
                .containsExactly(
                        new RecordingPublisher.Published(eventId, new Burst(wallet, 11, START.plusSeconds(10))));
        assertThat(output.getOut()
                        .lines()
                        .filter(line -> line.contains("WARN")
                                && line.contains("Fraud alert for transfer event " + eventId
                                        + " not published, retrying: java.lang.IllegalStateException: broker"
                                        + " unreachable")))
                .hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"""
                {"eventId": "%s", "type": "WithdrawalRequested", "version": 1, "occurredAt": "2026-12-09T12:00:00Z",
                 "payload": {"sourceWalletId": "%s"}}""", """
                {"eventId": "%s", "type": "TransferCompleted", "version": 2, "occurredAt": "2026-12-09T12:00:00Z",
                 "payload": {"sourceWalletId": "%s"}}""", """
                {"eventId": "%s", "type": "TransferCompleted", "version": "1", "occurredAt": "2026-12-09T12:00:00Z",
                 "payload": {"sourceWalletId": "%s"}}""", """
                {"eventId": "%s", "type": "TransferCompleted", "version": 1, "occurredAt": "2026-12-09T12:00:00Z",
                 "payload": "%s"}""", """
                {"eventId": "%s", "type": "TransferCompleted", "version": 1, "occurredAt": "2026-12-09T12:00:00Z",
                 "payload": {"sourceWalletId": "%s-0"}}""", """
                {"eventId": "%s", "type": "TransferCompleted", "version": 1, "occurredAt": "2026-12-09 12:00",
                 "payload": {"sourceWalletId": "%s"}}""", """
                {"eventId": "%s", "type": "TransferCompleted", "version": 1, "occurredAt": 1765281600,
                 "payload": {"sourceWalletId": "%s"}}""", """
                {"eventId": "%s", "type": "TransferCompleted", "version": 1, "occurredAt": "2026-12-09T12:05:01Z",
                 "payload": {"sourceWalletId": "%s"}}""", """
                {"eventId": "%s", "type": "TransferCompleted", "version": 1,
                 "occurredAt": "+1000000000-12-31T23:59:59.999999999Z", "payload": {"sourceWalletId": "%s"}}"""})
    @DisplayName("F5: a transfer event that cannot be read is logged with its event id and discarded")
    void unreadableEventDiscarded(String template, CapturedOutput output) {
        events.received(template.formatted(EVENT_ID, wallet));

        assertThat(output).contains("Transfer event " + EVENT_ID + " discarded");
        assertThat(publisher.published).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not json", "[]", "\"text\"", "{}", "{\"eventId\": \"1-1-1-1-1\"}", "{\"eventId\": 7}"})
    @DisplayName("F5: a transfer event without a valid event id is logged and discarded")
    void eventWithoutIdDiscarded(String message, CapturedOutput output) {
        events.received(message);

        assertThat(output).contains("Transfer event discarded");
        assertThat(publisher.published).isEmpty();
    }

    @Test
    @DisplayName("F5: a transfer dated in the future does not hide the following burst of its wallet")
    void futureTransferDoesNotHideBurst() {
        events.received(transfer(UUID.randomUUID(), wallet, START.plus(Duration.ofHours(1))));
        for (var i = 0; i < 11; i++) {
            events.received(transfer(UUID.randomUUID(), wallet, START.plusSeconds(i)));
        }

        assertThat(publisher.bursts()).containsExactly(new Burst(wallet, 11, START.plusSeconds(10)));
    }

    @Test
    @DisplayName("F5: a discarded event does not stop the following ones from being counted")
    void discardedEventDoesNotStopOthers() {
        events.received(null);
        for (var i = 0; i < 11; i++) {
            events.received(transfer(UUID.randomUUID(), wallet, START.plusSeconds(i)));
        }

        assertThat(publisher.bursts()).hasSize(1);
    }

    static String transfer(UUID eventId, UUID walletId, Instant occurredAt) {
        return """
                {"eventId": "%s", "type": "TransferCompleted", "version": 1, "occurredAt": "%s",
                 "payload": {"transferId": "%s", "sourceWalletId": "%s", "destinationWalletId": "%s",
                             "currency": "ARS", "amount": "1.00", "newField": true}}""".formatted(eventId, occurredAt, UUID.randomUUID(), walletId, UUID.randomUUID());
    }
}
