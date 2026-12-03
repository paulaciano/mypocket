-- W1, W12: a customer has at most one wallet per currency that is not closed; closed ones stay, with their
-- account numbers, next to the replacement.
ALTER TABLE wallets DROP CONSTRAINT uk_wallets_owner_currency;
CREATE UNIQUE INDEX uk_wallets_owner_currency_open ON wallets (owner_id, currency) WHERE status <> 'CLOSED';
