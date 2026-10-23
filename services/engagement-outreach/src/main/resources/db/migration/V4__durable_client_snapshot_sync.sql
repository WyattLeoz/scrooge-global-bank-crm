-- Consumer-owned checkpoints/staging, separate from live client facts and history.
ALTER TABLE client_profile_snapshot ALTER COLUMN account_types TYPE varchar(40)[];
ALTER TABLE client_profile_snapshot ALTER COLUMN total_initial_deposit TYPE numeric;
CREATE TABLE snapshot_sync_run (
 run_id uuid PRIMARY KEY, request_key uuid NOT NULL UNIQUE,
 legal_entity_id varchar(64) NOT NULL, caller_id varchar(128) NOT NULL,
 phase varchar(12) NOT NULL CHECK (phase IN ('CREATE','DOWNLOAD','READY','PUBLISHED','ABANDONED','REJECTED')),
 manifest jsonb, next_cursor text, last_client_id uuid, staged_count integer NOT NULL DEFAULT 0,
 created_at timestamptz NOT NULL, completed_at timestamptz, failure_code varchar(40),
 CHECK (staged_count >= 0)
);
CREATE UNIQUE INDEX uq_snapshot_open_run ON snapshot_sync_run(legal_entity_id)
 WHERE phase IN ('CREATE','DOWNLOAD','READY');
CREATE TABLE snapshot_sync_client (
 run_id uuid NOT NULL REFERENCES snapshot_sync_run, client_id uuid NOT NULL,
 payload jsonb NOT NULL, PRIMARY KEY(run_id, client_id)
);
CREATE TABLE snapshot_sync_page (
 run_id uuid NOT NULL REFERENCES snapshot_sync_run, cursor_key text NOT NULL,
 digest varchar(64) NOT NULL, PRIMARY KEY(run_id, cursor_key)
);
CREATE TABLE snapshot_publication (
 singleton integer PRIMARY KEY CHECK (singleton = 1), run_id uuid NOT NULL REFERENCES snapshot_sync_run,
 legal_entity_id varchar(64) NOT NULL, caller_id varchar(128) NOT NULL,
 manifest jsonb NOT NULL, content_digest varchar(64) NOT NULL, published_at timestamptz NOT NULL
);
CREATE TABLE snapshot_sync_anomaly (
 run_id uuid NOT NULL REFERENCES snapshot_sync_run, client_id uuid NOT NULL,
 reason varchar(40) NOT NULL, PRIMARY KEY(run_id, client_id, reason)
);
COMMENT ON TABLE snapshot_publication IS 'Freshness uses manifest capturedAt, never published_at.';
