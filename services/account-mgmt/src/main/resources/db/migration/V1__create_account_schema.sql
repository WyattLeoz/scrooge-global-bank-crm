CREATE TABLE bank_account (
  account_id UUID CONSTRAINT pk_bank_account PRIMARY KEY,
  client_id UUID NOT NULL,
  account_type VARCHAR(40) NOT NULL,
  account_status VARCHAR(30) NOT NULL,
  opening_date DATE NOT NULL,
  initial_deposit NUMERIC(19,4) NOT NULL,
  currency CHAR(3) NOT NULL,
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
  actor_subject VARCHAR(128) NOT NULL,
  client_id UUID NOT NULL,
  account_id UUID NOT NULL,
  action VARCHAR(40) NOT NULL,
  outcome VARCHAR(20) NOT NULL,
  occurred_at TIMESTAMPTZ NOT NULL,
  delivered_at TIMESTAMPTZ,
  attempts INTEGER NOT NULL DEFAULT 0,
  CONSTRAINT uq_audit_outbox_operation_action_actor UNIQUE(operation_id, action, actor_subject)
);
CREATE INDEX ix_audit_outbox_pending ON audit_outbox(occurred_at) WHERE delivered_at IS NULL;
