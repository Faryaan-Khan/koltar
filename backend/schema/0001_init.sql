-- Initial D1 schema. Apply with:
--   wrangler d1 migrations apply <database name> --remote
-- Times are milliseconds since the epoch (INTEGER). Rows keep the indexed
-- fields as columns and the full record as JSON in `data`, so new record
-- fields need no migration.

CREATE TABLE IF NOT EXISTS reports (
  id           TEXT PRIMARY KEY,
  uid          TEXT NOT NULL,
  client_id    TEXT NOT NULL,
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
CREATE INDEX IF NOT EXISTS idx_reports_cell ON reports (gh5, created_at);
CREATE INDEX IF NOT EXISTS idx_reports_status ON reports (status, expires_at);
CREATE INDEX IF NOT EXISTS idx_reports_expires ON reports (expires_at);
CREATE INDEX IF NOT EXISTS idx_reports_unsettled ON reports (expires_at)
  WHERE settled_at IS NULL AND status IN ('published', 'pending');

CREATE TABLE IF NOT EXISTS idempotency (
  uid       TEXT NOT NULL,
  client_id TEXT NOT NULL,
  report_id TEXT NOT NULL,
  merged    INTEGER NOT NULL DEFAULT 0,
  at        INTEGER NOT NULL,
  PRIMARY KEY (uid, client_id)
);
CREATE INDEX IF NOT EXISTS idx_idempotency_at ON idempotency (at);

CREATE TABLE IF NOT EXISTS votes (
  report_id    TEXT NOT NULL,
  uid          TEXT NOT NULL,
  kind         TEXT NOT NULL CHECK (kind IN ('still_there', 'gone')),
  at           INTEGER NOT NULL,
  contradicted INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (report_id, uid)
);

CREATE TABLE IF NOT EXISTS accounts (
  uid        TEXT PRIMARY KEY,
  created_at INTEGER NOT NULL,
  data       TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS warnings (
  id         TEXT PRIMARY KEY,
  active     INTEGER NOT NULL DEFAULT 1,
  expires_at INTEGER,
  ended_at   INTEGER,
  data       TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_warnings_active ON warnings (active, expires_at);

CREATE TABLE IF NOT EXISTS meta (
  key   TEXT PRIMARY KEY,
  value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS probe_batches (
  id          TEXT PRIMARY KEY,
  received_at INTEGER NOT NULL,
  area        TEXT,
  points      TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_probe_batches_received ON probe_batches (received_at);

CREATE TABLE IF NOT EXISTS segment_speeds (
  way_id         INTEGER NOT NULL,
  dir            TEXT NOT NULL CHECK (dir IN ('fwd', 'bwd')),
  hour           INTEGER NOT NULL,
  kph            REAL NOT NULL,
  free_flow_kph  REAL NOT NULL,
  samples        INTEGER NOT NULL,
  distinct_trips INTEGER NOT NULL CHECK (distinct_trips >= 3),
  lat            REAL,
  lng            REAL,
  bearing        INTEGER,
  updated_at     INTEGER NOT NULL,
  PRIMARY KEY (way_id, dir, hour)
);
CREATE INDEX IF NOT EXISTS idx_segment_speeds_place ON segment_speeds (lat, lng);
CREATE INDEX IF NOT EXISTS idx_segment_speeds_updated ON segment_speeds (updated_at);

CREATE TABLE IF NOT EXISTS devices (
  key        TEXT PRIMARY KEY,
  token      TEXT NOT NULL,
  lang       TEXT NOT NULL,
  area       TEXT,
  cells      TEXT NOT NULL,
  topics     TEXT NOT NULL,
  subscribed TEXT NOT NULL,
  in_sync    INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_devices_updated ON devices (updated_at);
CREATE INDEX IF NOT EXISTS idx_devices_unsynced ON devices (updated_at) WHERE in_sync = 0;

CREATE TABLE IF NOT EXISTS admin_closures (
  id         TEXT PRIMARY KEY,
  until      INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  data       TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_admin_closures_until ON admin_closures (until);
