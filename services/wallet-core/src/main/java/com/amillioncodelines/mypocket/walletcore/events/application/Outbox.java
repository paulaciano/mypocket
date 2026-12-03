package com.amillioncodelines.mypocket.walletcore.events.application;

import com.amillioncodelines.mypocket.walletcore.events.domain.OutboxEvent;
import com.amillioncodelines.mypocket.walletcore.events.infrastructure.OutboxEventRepository;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
public class Outbox {

    private final OutboxEventRepository events;
    private final JsonMapper json;

    Outbox(OutboxEventRepository events, JsonMapper json) {
        this.events = events;
        this.json = json;
    }

    /** E1: written in the transfer's transaction, keyed by the sender wallet. */
    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvent transferCompleted(TransferCompleted payload, Instant occurredAt) {
        return events.save(new OutboxEvent(
                "TransferCompleted", payload.sourceWalletId(), json.writeValueAsString(payload), occurredAt));
    }
}
