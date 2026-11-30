-- CO6, CO8: the provider's reference of a settlement, to recognise a repeated one.
ALTER TABLE withdrawals ADD COLUMN provider_reference VARCHAR(100);
ALTER TABLE withdrawals
    ADD CONSTRAINT ck_withdrawals_reference_settled CHECK (provider_reference IS NULL OR status <> 'PENDING');
