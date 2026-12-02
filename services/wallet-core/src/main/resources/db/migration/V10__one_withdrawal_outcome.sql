-- CO8, CO13: a withdrawal is either completed or reversed, never both, also for anyone writing to the
-- database directly. Both transactions carry the withdrawal id as their reference.
CREATE UNIQUE INDEX uk_transactions_withdrawal_outcome ON transactions (external_reference)
    WHERE type IN ('WITHDRAWAL_SETTLEMENT', 'WITHDRAWAL_REVERSAL');
