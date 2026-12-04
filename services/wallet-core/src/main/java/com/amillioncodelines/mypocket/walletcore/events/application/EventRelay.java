package com.amillioncodelines.mypocket.walletcore.events.application;

import com.amillioncodelines.mypocket.walletcore.events.domain.OutboxEvent;
import com.amillioncodelines.mypocket.walletcore.events.infrastructure.KafkaTopics;
import com.amillioncodelines.mypocket.walletcore.events.infrastructure.OutboxEventRepository;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.event.ContextRestartedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Publishes the outbox to Kafka in creation order, one pass at a time across all instances (ADR-0006). */
@Service
@EnableConfigurationProperties(RelayProperties.class)
public class EventRelay {

    private static final Logger log = LoggerFactory.getLogger(EventRelay.class);

    /** Key of the PostgreSQL advisory lock that only one pass holds at a time (E3). */
    public static final long RELAY_LOCK = 0x6d79706f636b6574L;

    private static final int VERSION = 1;
    private static final Map<String, String> TOPICS = Map.of("TransferCompleted", KafkaTopics.TRANSFERS);

    private enum Outcome {
        DONE,
        MORE,
        LOCKED
    }

    private final OutboxEventRepository events;
    private final EventPublisher publisher;
    private final RelayTimer timer;
    private final RelayProperties properties;
    private final TransactionTemplate transactions;
    private final JsonMapper json;
    private final Clock clock;

    /** Consecutive failed passes; only the relay thread touches it. */
    private int failures;

    EventRelay(
            OutboxEventRepository events,
            EventPublisher publisher,
            RelayTimer timer,
            RelayProperties properties,
            PlatformTransactionManager transactionManager,
            JsonMapper json,
            Clock clock) {
        this.events = events;
        this.publisher = publisher;
        this.timer = timer;
        this.properties = properties;
        this.transactions = new TransactionTemplate(transactionManager);
        this.json = json;
        this.clock = clock;
    }

    @TransactionalEventListener
    void eventWritten(OutboxEventWritten written) {
        timer.runSoon(this::pass);
    }

    /**
     * Events left pending by a stop or an outage go out once the application is back. This pass also connects to
     * Kafka, so fraud alerts are consumed before the first transfer.
     */
    @EventListener({ApplicationReadyEvent.class, ContextRestartedEvent.class})
    void started() {
        timer.runSoon(this::pass);
    }

    void pass() {
        try {
            publisher.connect();
            Outcome outcome;
            do {
                outcome = transactions.execute(status -> publishBatch());
            } while (outcome == Outcome.MORE);
            failures = 0;
            if (outcome == Outcome.LOCKED) {
                // The pass holding the lock may have read the outbox before our event committed.
                timer.runIn(properties.busyRetry(), this::pass);
            }
        } catch (RuntimeException ex) {
            failures++;
            var delay = backoff();
            log.warn("Event relay could not publish ({}); retrying in {}", ex.getMessage(), delay);
            timer.runIn(delay, this::pass);
        }
    }

    private Outcome publishBatch() {
        if (!events.tryRelayLock(RELAY_LOCK)) {
            return Outcome.LOCKED;
        }
        var pending = events.findPending(Limit.of(properties.batchSize()));
        for (var event : pending) {
            publisher.publish(TOPICS.get(event.type()), event.aggregateKey(), envelope(event));
            event.markPublished(clock.instant());
        }
        return pending.size() < properties.batchSize() ? Outcome.DONE : Outcome.MORE;
    }

    private String envelope(OutboxEvent event) {
        var envelope = json.createObjectNode();
        envelope.put("eventId", event.id().toString());
        envelope.put("type", event.type());
        envelope.put("version", VERSION);
        envelope.put("occurredAt", event.createdAt().toString());
        envelope.set("payload", json.readTree(event.payload()));
        return json.writeValueAsString(envelope);
    }

    private Duration backoff() {
        var delay = properties.initialDelay().multipliedBy(1L << Math.min(failures - 1, 20));
        return delay.compareTo(properties.maxDelay()) > 0 ? properties.maxDelay() : delay;
    }
}
