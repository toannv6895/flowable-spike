-- L58 (Robert 31/12/2026): standalone form submit idempotency.
-- One accepted submission per tenant+form+actor+Idempotency-Key;
-- payload_hash distinguishes replay (same payload) from conflict
-- (same key, different payload -> 409 in FormSubmissionService).
ALTER TABLE form_submission
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(128);
ALTER TABLE form_submission
    ADD COLUMN IF NOT EXISTS payload_hash VARCHAR(64);
CREATE UNIQUE INDEX IF NOT EXISTS uq_form_submission_idempotency
    ON form_submission (tenant_id, form_key, actor, idempotency_key)
    WHERE idempotency_key IS NOT NULL;
