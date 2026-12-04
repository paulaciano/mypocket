-- W6, W13: a fraud alert restricts a wallet on behalf of the fraud detector, which is not a user.
ALTER TABLE wallet_status_changes ALTER COLUMN changed_by DROP NOT NULL;
ALTER TABLE wallet_status_changes DROP CONSTRAINT ck_wallet_status_changes_role;
ALTER TABLE wallet_status_changes ADD CONSTRAINT ck_wallet_status_changes_role
    CHECK (changed_by_role IN ('ADMIN', 'CUSTOMER', 'FRAUD_DETECTOR'));
ALTER TABLE wallet_status_changes ADD CONSTRAINT ck_wallet_status_changes_changed_by
    CHECK ((changed_by_role = 'FRAUD_DETECTOR') = (changed_by IS NULL));
ALTER TABLE wallet_status_changes ADD CONSTRAINT ck_wallet_status_changes_fraud_reason
    CHECK (changed_by_role <> 'FRAUD_DETECTOR' OR reason IS NOT NULL);

-- E2: events already consumed, so a repeated delivery changes nothing.
CREATE TABLE processed_events (
    event_id     UUID        PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL
);
