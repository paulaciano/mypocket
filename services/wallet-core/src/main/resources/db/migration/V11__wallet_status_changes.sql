-- W13: every status change of a wallet, kept for audit. The reason is internal (W14).
CREATE TABLE wallet_status_changes (
    id              UUID         PRIMARY KEY,
    wallet_id       UUID         NOT NULL REFERENCES wallets (id),
    previous_status VARCHAR(16),
    new_status      VARCHAR(16)  NOT NULL,
    reason          VARCHAR(200),
    changed_by_role VARCHAR(16)  NOT NULL,
    changed_by      UUID         NOT NULL REFERENCES users (id),
    created_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_wallet_status_changes_previous CHECK (
        previous_status IN ('ACTIVE', 'DEBIT_BLOCKED', 'FROZEN', 'CLOSED')),
    CONSTRAINT ck_wallet_status_changes_new CHECK (new_status IN ('ACTIVE', 'DEBIT_BLOCKED', 'FROZEN', 'CLOSED')),
    CONSTRAINT ck_wallet_status_changes_role CHECK (changed_by_role IN ('ADMIN', 'CUSTOMER')),
    CONSTRAINT ck_wallet_status_changes_admin_reason CHECK (changed_by_role <> 'ADMIN' OR reason IS NOT NULL)
);

CREATE INDEX ix_wallet_status_changes_wallet ON wallet_status_changes (wallet_id, created_at);

CREATE TRIGGER tg_wallet_status_changes_append_only
    BEFORE UPDATE OR DELETE ON wallet_status_changes
    FOR EACH ROW EXECUTE FUNCTION reject_audit_change();
CREATE TRIGGER tg_wallet_status_changes_no_truncate
    BEFORE TRUNCATE ON wallet_status_changes
    FOR EACH STATEMENT EXECUTE FUNCTION reject_audit_change();
