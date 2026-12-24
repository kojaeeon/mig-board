CREATE TABLE IF NOT EXISTS mapping (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  track TEXT NOT NULL CHECK(track IN ('ORACLE_TIBERO','TIBERO_UPGRADE','INHOUSE')),
  source_table TEXT NOT NULL,
  source_column TEXT NOT NULL,
  target_table TEXT NOT NULL,
  target_column TEXT NOT NULL,
  business_name TEXT NOT NULL,
  transform_rule TEXT NOT NULL,
  owner TEXT NOT NULL,
  status TEXT NOT NULL CHECK(status IN ('DRAFT','SUBMITTED','APPROVED','RETURNED')),
  version INTEGER NOT NULL DEFAULT 1 CHECK(version > 0),
  changed_at TEXT NOT NULL,
  review_note TEXT NOT NULL DEFAULT ''
);
CREATE TABLE IF NOT EXISTS mapping_history (
  history_id INTEGER PRIMARY KEY AUTOINCREMENT,
  mapping_id INTEGER NOT NULL REFERENCES mapping(id),
  version INTEGER NOT NULL,
  track TEXT NOT NULL,
  source_table TEXT NOT NULL,
  source_column TEXT NOT NULL,
  target_table TEXT NOT NULL,
  target_column TEXT NOT NULL,
  business_name TEXT NOT NULL,
  transform_rule TEXT NOT NULL,
  owner TEXT NOT NULL,
  status TEXT NOT NULL,
  changed_at TEXT NOT NULL,
  review_note TEXT NOT NULL,
  actor TEXT NOT NULL,
  action TEXT NOT NULL,
  UNIQUE(mapping_id, version)
);
CREATE INDEX IF NOT EXISTS ix_mapping_track_status ON mapping(track,status);
