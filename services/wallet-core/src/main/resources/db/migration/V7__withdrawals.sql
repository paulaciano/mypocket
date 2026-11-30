-- CO1, CO5: a customer's request to move money out to an external account. Its money waits in
-- WITHDRAWALS_IN_TRANSIT until the provider settles it.
CREATE TABLE withdrawals (
    id          UUID          PRIMARY KEY,
    wallet_id   UUID          NOT NULL REFERENCES wallets (id),
    currency    VARCHAR(3)    NOT NULL,
    amount      NUMERIC(19,2) NOT NULL,
    destination VARCHAR(100)  NOT NULL,
    status      VARCHAR(16)   NOT NULL,
    created_at  TIMESTAMPTZ   NOT NULL,
    settled_at  TIMESTAMPTZ,
    CONSTRAINT ck_withdrawals_currency CHECK (currency IN ('ARS', 'USD')),
    CONSTRAINT ck_withdrawals_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_withdrawals_status CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_withdrawals_settled CHECK ((status = 'PENDING') = (settled_at IS NULL))
);

CREATE INDEX ix_withdrawals_wallet ON withdrawals (wallet_id, created_at);
