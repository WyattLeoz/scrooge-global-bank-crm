CREATE TABLE document_analysis (
 id uuid PRIMARY KEY,
 client_id uuid NOT NULL,
 actor_id uuid NOT NULL,
 idempotency_key varchar(128) NOT NULL,
 sha256 char(64) NOT NULL,
 object_key text NOT NULL,
 content_type varchar(20) NOT NULL CHECK (content_type IN ('image/jpeg','image/png')),
 width integer NOT NULL,
 height integer NOT NULL,
 status varchar(16) NOT NULL CHECK (status IN ('QUEUED','RUNNING','COMPLETED','PARTIAL','FAILED')),
 created_at timestamptz NOT NULL DEFAULT now(),
 updated_at timestamptz NOT NULL DEFAULT now(),
 attempts integer NOT NULL DEFAULT 0,
 lease_id uuid,
 lease_until timestamptz,
 result jsonb,
 mask_key text,
 UNIQUE (actor_id, client_id, idempotency_key)
);
CREATE INDEX document_analysis_pending ON document_analysis (status, created_at)
 WHERE status IN ('QUEUED','RUNNING');
