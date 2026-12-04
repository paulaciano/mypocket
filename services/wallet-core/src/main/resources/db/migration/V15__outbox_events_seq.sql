-- E3: the relay follows the order in which the database inserted the events, not the clocks of the instances.
-- Events of a wallet are inserted while it is locked, so this is their commit order.
ALTER TABLE outbox_events ADD COLUMN seq BIGINT GENERATED ALWAYS AS IDENTITY;

DROP INDEX ix_outbox_events_pending;
CREATE INDEX ix_outbox_events_pending ON outbox_events (seq) WHERE published_at IS NULL;
