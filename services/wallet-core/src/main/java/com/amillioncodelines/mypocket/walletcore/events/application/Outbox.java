package com.amillioncodelines.mypocket.walletcore.events.application;

import com.amillioncodelines.mypocket.walletcore.events.domain.OutboxEvent;
import com.amillioncodelines.mypocket.walletcore.events.infrastructure.OutboxEventRepository;
import java.time.Instant;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class Outbox {

    private final OutboxEventRepository events;
    private final JsonMapper json;
    private final ApplicationEventPublisher written;

    Outbox(OutboxEventRepository events, JsonMapper json, ApplicationEventPublisher written) {
        this.events = events;
        this.json = json;
        this.written = written;
    }

    /** E1: written in the transfer's transaction, keyed by the sender wallet. */
    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent transferCompleted(TransferCompleted payload, Instant occurredAt) {
        var event = events.save(new OutboxEvent(
                "TransferCompleted", payload.sourceWalletId(), json.writeValueAsString(payload), occurredAt));
        written.publishEvent(new OutboxEventWritten());
        return event;
    }
}
