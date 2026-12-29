-- 30-day retention (docs/privacy.md): votes older than 30 days are deleted and
-- reports older than 30 days lose their account id and client id. SQLite
-- cannot drop NOT NULL from a column, so the reports table is rebuilt with
-- nullable uid and client_id; rows and indexes are carried over unchanged.

CREATE TABLE reports_new (
  id           TEXT PRIMARY KEY,
  uid          TEXT,
  client_id    TEXT,
  type         TEXT NOT NULL,
  gh5          TEXT NOT NULL,
  area         TEXT,
  lat          REAL NOT NULL,
  lng          REAL NOT NULL,
  status       TEXT NOT NULL,
  confidence   REAL NOT NULL DEFAULT 0,
  routable     INTEGER NOT NULL DEFAULT 0,
  created_at   INTEGER NOT NULL,
  expires_at   INTEGER NOT NULL,
  published_at INTEGER,
  settled_at   INTEGER,
  data         TEXT NOT NULL
);
INSERT INTO reports_new (id, uid, client_id, type, gh5, area, lat, lng, status, confidence, routable,
  created_at, expires_at, published_at, settled_at, data)
SELECT id, uid, client_id, type, gh5, area, lat, lng, status, confidence, routable,
  created_at, expires_at, published_at, settled_at, data
FROM reports;
DROP TABLE reports;
ALTER TABLE reports_new RENAME TO reports;

CREATE INDEX IF NOT EXISTS idx_reports_cell ON reports (gh5, created_at);
CREATE INDEX IF NOT EXISTS idx_reports_status ON reports (status, expires_at);
CREATE INDEX IF NOT EXISTS idx_reports_expires ON reports (expires_at);
CREATE INDEX IF NOT EXISTS idx_reports_unsettled ON reports (expires_at)
  WHERE settled_at IS NULL AND status IN ('published', 'pending');
-- Reports that still carry an account id, oldest first, for the daily strip.
CREATE INDEX IF NOT EXISTS idx_reports_with_account ON reports (created_at)
  WHERE uid IS NOT NULL OR client_id IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_votes_at ON votes (at);
