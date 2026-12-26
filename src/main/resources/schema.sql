CREATE TABLE IF NOT EXISTS mapping (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  track TEXT NOT NULL CHECK(track IN ('ORACLE_TIBERO','TIBERO_UPGRADE')),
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
CREATE TABLE IF NOT EXISTS app_account (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  username TEXT NOT NULL UNIQUE,
  owner_key TEXT NOT NULL UNIQUE,
  display_name TEXT NOT NULL,
  password_hash TEXT NOT NULL,
  role TEXT NOT NULL CHECK(role IN ('ADMIN','BUSINESS')),
  enabled INTEGER NOT NULL DEFAULT 1,
  version INTEGER NOT NULL DEFAULT 1,
  created_at TEXT NOT NULL,
  updated_at TEXT NOT NULL,
  deleted_at TEXT
);
CREATE TABLE IF NOT EXISTS account_username (
  username TEXT PRIMARY KEY,
  account_id INTEGER NOT NULL REFERENCES app_account(id)
);
CREATE TABLE IF NOT EXISTS account_audit (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  account_id INTEGER NOT NULL REFERENCES app_account(id),
  action TEXT NOT NULL,
  actor TEXT NOT NULL,
  detail TEXT NOT NULL,
  changed_at TEXT NOT NULL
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

CREATE TABLE IF NOT EXISTS etl_connection (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  protocol TEXT NOT NULL CHECK(protocol IN ('JDBC','ODBC')),
  db_type TEXT NOT NULL,
  endpoint TEXT NOT NULL,
  driver TEXT NOT NULL DEFAULT '',
  username TEXT NOT NULL DEFAULT '',
  credential_ref TEXT NOT NULL DEFAULT '',
  demo_group TEXT NOT NULL DEFAULT '',
  demo_role TEXT NOT NULL DEFAULT '',
  created_at TEXT NOT NULL
);
CREATE TABLE IF NOT EXISTS etl_plan (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  name TEXT NOT NULL,
  track TEXT NOT NULL,
  source_id INTEGER NOT NULL REFERENCES etl_connection(id),
  target_id INTEGER NOT NULL REFERENCES etl_connection(id),
  mappings_json TEXT NOT NULL,
  batch_size INTEGER NOT NULL,
  note TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL DEFAULT 'DRAFT',
  created_by TEXT NOT NULL,
  created_at TEXT NOT NULL,
  checked_at TEXT,
  check_message TEXT NOT NULL DEFAULT ''
);
CREATE TABLE IF NOT EXISTS etl_run (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  plan_id INTEGER NOT NULL REFERENCES etl_plan(id),
  status TEXT NOT NULL,
  started_at TEXT NOT NULL,
  finished_at TEXT,
  copied INTEGER NOT NULL DEFAULT 0,
  source_count INTEGER,
  target_count INTEGER,
  mismatch_count INTEGER,
  message TEXT NOT NULL DEFAULT ''
);
CREATE TABLE IF NOT EXISTS etl_plan_deletion (
  plan_id INTEGER PRIMARY KEY REFERENCES etl_plan(id),
  deleted_by TEXT NOT NULL,
  deleted_at TEXT NOT NULL
);
