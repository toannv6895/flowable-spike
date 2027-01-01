-- Robert L78: automatic email recovery. attempts/next_attempt_at let
-- the recovery worker retry QUEUED/FAILED rows with backoff and stop
-- at a bounded attempt count instead of manual-only retry.
-- Expand-only (additive, nullable/defaulted) so the previous app
-- version keeps running against this schema during rollback.
ALTER TABLE notification_email_queue
    ADD COLUMN IF NOT EXISTS attempts INTEGER NOT NULL DEFAULT 0;
ALTER TABLE notification_email_queue
    ADD COLUMN IF NOT EXISTS next_attempt_at TIMESTAMPTZ;
CREATE INDEX IF NOT EXISTS idx_notif_email_recovery_due
    ON notification_email_queue (status, next_attempt_at, id);
