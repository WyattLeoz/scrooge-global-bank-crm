-- Production-shaped, non-production Account Management source fixture for the Task 6.1 rehearsal.
--
-- This is the FINAL source schema (after account-management V1..V5): `bank_account` with a nullable
-- `deleted_at` and `record_version`, `audit_outbox` with durable delivery state, and
-- `reservation_commit_outbox`. The source does NOT have `account_notification_outbox`; that table
-- was introduced by Client Management, so the migrator must tolerate its absence.
--
-- Timestamps are literal UTC instants so source and target digests are deterministic.

CREATE TABLE bank_account (
  account_id UUID CONSTRAINT pk_bank_account PRIMARY KEY,
  client_id UUID NOT NULL,
  account_type VARCHAR(40) NOT NULL,
  account_status VARCHAR(30) NOT NULL,
  opening_date DATE NOT NULL,
  initial_deposit NUMERIC(19,4) NOT NULL,
  currency VARCHAR(3) NOT NULL,
  branch_id VARCHAR(40) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL,
  deleted_at TIMESTAMPTZ,
  record_version BIGINT NOT NULL DEFAULT 0,
  CONSTRAINT ck_bank_account_initial_deposit CHECK (initial_deposit >= 0),
  CONSTRAINT ck_bank_account_currency CHECK (currency = 'SGD'),
  CONSTRAINT ck_bank_account_deleted CHECK (deleted_at IS NULL OR deleted_at >= created_at)
);
CREATE INDEX ix_bank_account_client_active ON bank_account(client_id, account_id) WHERE deleted_at IS NULL;

CREATE TABLE audit_outbox (
  event_id UUID CONSTRAINT pk_audit_outbox PRIMARY KEY,
  operation_id VARCHAR(128) NOT NULL,
  correlation_id VARCHAR(128) NOT NULL,
  actor_id VARCHAR(128) NOT NULL,
  client_id UUID NOT NULL,
  account_id UUID,
  action VARCHAR(40) NOT NULL,
  outcome VARCHAR(20) NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL,
  delivered_at TIMESTAMPTZ,
  attempts INTEGER NOT NULL DEFAULT 0,
  delivery_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
  next_attempt_at TIMESTAMPTZ NOT NULL,
  last_error_category VARCHAR(40),
  failed_at TIMESTAMPTZ,
  redrive_count INTEGER NOT NULL DEFAULT 0,
  CONSTRAINT uq_audit_outbox_operation_action_actor UNIQUE (operation_id, action, actor_id),
  CONSTRAINT ck_audit_outbox_delivery_status CHECK (delivery_status IN ('PENDING', 'DELIVERED', 'FAILED'))
);

CREATE TABLE reservation_commit_outbox (
  command_id UUID CONSTRAINT pk_reservation_commit_outbox PRIMARY KEY,
  reservation_id UUID NOT NULL,
  correlation_id VARCHAR(128) NOT NULL,
  created_at TIMESTAMPTZ NOT NULL,
  completed_at TIMESTAMPTZ,
  attempts INTEGER NOT NULL DEFAULT 0,
  CONSTRAINT uq_reservation_commit_outbox_reservation UNIQUE (reservation_id)
);

INSERT INTO bank_account (account_id, client_id, account_type, account_status, opening_date,
                          initial_deposit, currency, branch_id, created_at, deleted_at, record_version)
VALUES
  ('22222222-2222-2222-2222-222222222222', '11111111-1111-1111-1111-111111111111', 'Savings', 'Active',
   '2026-09-12', 1250.5000, 'SGD', 'SG-CBD-01', '2026-09-12T00:00:00Z', NULL, 0),
  ('33333333-3333-3333-3333-333333333333', '11111111-1111-1111-1111-111111111111', 'Current', 'Closed',
   '2026-08-01', 0.0000, 'SGD', 'SG-ORCH-02', '2026-08-01T00:00:00Z', '2026-08-15T00:00:00Z', 4);

INSERT INTO audit_outbox (event_id, operation_id, correlation_id, actor_id, client_id, account_id, action,
                          outcome, occurred_at, delivered_at, attempts, delivery_status, next_attempt_at,
                          last_error_category, failed_at, redrive_count)
VALUES
  ('44444444-4444-4444-4444-444444444444', 'op-created-1', 'corr-1', 'agent-1',
   '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'ACCOUNT_CREATED',
   'SUCCEEDED', '2026-09-12T00:00:00Z', NULL, 0, 'PENDING', '2026-09-12T00:00:00Z', NULL, NULL, 0),
  ('55555555-5555-5555-5555-555555555555', 'op-read-2', 'corr-2', 'agent-1',
   '11111111-1111-1111-1111-111111111111', '22222222-2222-2222-2222-222222222222', 'ACCOUNT_READ',
   'SUCCEEDED', '2026-09-12T01:00:00Z', '2026-09-12T01:00:05Z', 1, 'DELIVERED', '2026-09-12T01:00:00Z',
   NULL, NULL, 0);

INSERT INTO reservation_commit_outbox (command_id, reservation_id, correlation_id, created_at, completed_at, attempts)
VALUES
  ('66666666-6666-6666-6666-666666666666', '77777777-7777-7777-7777-777777777777', 'corr-1',
   '2026-09-12T00:00:00Z', NULL, 0);
