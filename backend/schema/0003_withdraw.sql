-- Withdrawing a report (DELETE /v1/reports/{id}). An idempotency record of a
-- merged upload keeps the time of the still_there vote it wrote (vote_at, null
-- when it wrote none), so a withdraw removes that vote and no other, and the
-- time the upload was withdrawn, so a retry of the same clientId answers
-- "withdrawn" rather than counting it again. Records are still dropped after a day.
ALTER TABLE idempotency ADD COLUMN vote_at INTEGER;
ALTER TABLE idempotency ADD COLUMN withdrawn_at INTEGER;
CREATE INDEX IF NOT EXISTS idx_idempotency_report ON idempotency (uid, report_id);
