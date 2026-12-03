-- ADR-0006: events written in the same transaction as the change they describe (E1), published later by the relay.
CREATE TABLE outbox_events (
    id            UUID         PRIMARY KEY,
    type          VARCHAR(50)  NOT NULL,
    aggregate_key UUID         NOT NULL,
    payload       TEXT         NOT NULL,
    created_at    TIMESTAMPTZ  NOT NULL,
    published_at  TIMESTAMPTZ,
    CONSTRAINT ck_outbox_events_type CHECK (type IN ('TransferCompleted'))
);

CREATE INDEX ix_outbox_events_pending ON outbox_events (created_at, id) WHERE published_at IS NULL;
