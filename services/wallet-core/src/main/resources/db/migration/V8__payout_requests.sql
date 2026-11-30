-- CO10-CO12, ADR-0011: the payout request of each withdrawal. The next step is stored, so it survives a
-- restart.
ALTER TABLE withdrawals
    ADD COLUMN payout_state       VARCHAR(32) NOT NULL DEFAULT 'TO_REQUEST',
    ADD COLUMN payout_attempts    INTEGER     NOT NULL DEFAULT 0,
    ADD COLUMN next_attempt_at    TIMESTAMPTZ,
    ADD COLUMN payout_accepted_at TIMESTAMPTZ;
ALTER TABLE withdrawals ALTER COLUMN payout_state DROP DEFAULT;
ALTER TABLE withdrawals ALTER COLUMN payout_attempts DROP DEFAULT;
ALTER TABLE withdrawals
    ADD CONSTRAINT ck_withdrawals_payout_state
        CHECK (payout_state IN ('TO_REQUEST', 'REQUESTED', 'CANCELLATION_REQUESTED')),
    ADD CONSTRAINT ck_withdrawals_payout_attempts CHECK (payout_attempts >= 0);

UPDATE withdrawals SET next_attempt_at = created_at WHERE status = 'PENDING';

