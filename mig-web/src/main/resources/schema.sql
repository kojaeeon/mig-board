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

-- MD document ledger: every transition appends an immutable snapshot.
CREATE TABLE IF NOT EXISTS md_document (
  id TEXT PRIMARY KEY,
  owner TEXT NOT NULL,
  current_version INTEGER NOT NULL CHECK(current_version > 0)
);
CREATE TABLE IF NOT EXISTS md_revision (
  document_id TEXT NOT NULL REFERENCES md_document(id),
  version INTEGER NOT NULL,
  title TEXT NOT NULL,
  track TEXT NOT NULL,
  target_table TEXT NOT NULL,
  markdown TEXT NOT NULL,
  sha256 TEXT NOT NULL,
  status TEXT NOT NULL CHECK(status IN ('DRAFT','SUBMITTED','RETURNED','APPROVED')),
  actor TEXT NOT NULL,
  changed_at TEXT NOT NULL,
  note TEXT NOT NULL,
  PRIMARY KEY(document_id,version)
);
CREATE INDEX IF NOT EXISTS ix_md_document_owner ON md_document(owner);
CREATE TABLE IF NOT EXISTS md_evidence (
  attempt TEXT PRIMARY KEY,
  document_id TEXT NOT NULL,
  version INTEGER NOT NULL,
  md_sha256 TEXT NOT NULL,
  status TEXT NOT NULL,
  lab INTEGER NOT NULL,
  source_rows INTEGER NOT NULL,
  target_rows INTEGER NOT NULL,
  identical_rows INTEGER NOT NULL,
  expected_sha256 TEXT,
  started_at TEXT NOT NULL,
  finished_at TEXT NOT NULL,
  imported_by TEXT NOT NULL,
  imported_at TEXT NOT NULL,
  FOREIGN KEY(document_id,version) REFERENCES md_revision(document_id,version)
);
CREATE TABLE IF NOT EXISTS md_cutover_plan (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  created_by TEXT NOT NULL,
  created_at TEXT NOT NULL,
  refs_json TEXT NOT NULL
);

-- Immutable AS-IS schema snapshots; latest complete snapshot wins by profile/schema.
CREATE TABLE IF NOT EXISTS meta_snapshot (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  profile TEXT NOT NULL,
  engine TEXT NOT NULL,
  db_version TEXT,
  schema_name TEXT NOT NULL,
  captured_at TEXT NOT NULL,
  imported_at TEXT NOT NULL,
  imported_by TEXT NOT NULL,
  method TEXT NOT NULL CHECK(method IN ('JDBC','IMPORT')),
  lab INTEGER NOT NULL CHECK(lab IN (0,1)),
  sha256 TEXT NOT NULL,
  table_count INTEGER NOT NULL,
  payload_json TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_meta_latest ON meta_snapshot(profile,schema_name,id DESC);
CREATE TABLE IF NOT EXISTS meta_table (
  snapshot_id INTEGER NOT NULL REFERENCES meta_snapshot(id),
  table_name TEXT NOT NULL,
  comment TEXT,
  column_count INTEGER NOT NULL,
  definition_json TEXT NOT NULL,
  sha256 TEXT NOT NULL,
  PRIMARY KEY(snapshot_id,table_name)
);
CREATE TABLE IF NOT EXISTS meta_column (
  snapshot_id INTEGER NOT NULL,
  table_name TEXT NOT NULL,
  ordinal INTEGER NOT NULL,
  column_name TEXT NOT NULL,
  data_type TEXT NOT NULL,
  byte_length INTEGER,
  char_length INTEGER,
  char_used TEXT,
  precision_num INTEGER,
  scale_num INTEGER,
  nullable INTEGER NOT NULL,
  comment TEXT,
  default_text TEXT,
  PRIMARY KEY(snapshot_id,table_name,column_name),
  FOREIGN KEY(snapshot_id,table_name) REFERENCES meta_table(snapshot_id,table_name)
);
CREATE TABLE IF NOT EXISTS md_revision_catalog (
  document_id TEXT NOT NULL,
  version INTEGER NOT NULL,
  snapshot_id INTEGER NOT NULL REFERENCES meta_snapshot(id),
  table_sha256 TEXT NOT NULL,
  PRIMARY KEY(document_id,version),
  FOREIGN KEY(document_id,version) REFERENCES md_revision(document_id,version)
);
