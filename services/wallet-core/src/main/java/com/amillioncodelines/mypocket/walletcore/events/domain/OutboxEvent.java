package com.amillioncodelines.mypocket.walletcore.events.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

/** An event waiting in the outbox, or already published (ADR-0006). Its id is the event id. */
@Entity
@Table(name = "outbox_events")
public class OutboxEvent {

    @Id
    @GeneratedValue
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    /** Assigned by the database on insert; the relay publishes in this order (E3). */
    @Column(insertable = false, updatable = false)
    private Long seq;

    @Column(nullable = false)
    private String type;

    /** The Kafka key: events with the same key keep their order (E3). */
    @Column(name = "aggregate_key", nullable = false)
    private UUID aggregateKey;

    @Column(nullable = false)
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "published_at")
    private Instant publishedAt;

    protected OutboxEvent() {}

    public OutboxEvent(String type, UUID aggregateKey, String payload, Instant createdAt) {
        this.type = type;
        this.aggregateKey = aggregateKey;
        this.payload = payload;
        this.createdAt = createdAt;
    }

    public void markPublished(Instant at) {
        publishedAt = at;
    }

    public UUID id() {
        return id;
    }

    public String type() {
        return type;
    }

    public UUID aggregateKey() {
        return aggregateKey;
    }

    public String payload() {
        return payload;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant publishedAt() {
        return publishedAt;
    }
}
