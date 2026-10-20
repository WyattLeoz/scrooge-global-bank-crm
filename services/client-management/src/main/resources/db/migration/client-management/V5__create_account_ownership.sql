-- Phase 1 Task 1.1: Client Management takes ownership of bank-account records.
--
-- This migration ports the Account Management `bank_account` schema into Client Management's
-- own schema so the two aggregates live behind one service database and one transaction
-- boundary. It preserves the source columns, identifier shape, lifecycle state, timestamps,
-- optimistic-lock state, and soft-deletion state, then adds the Client Management ownership
-- guarantees that the standalone Account database could not express:
--
--   * a foreign key that ties every account to a real client row (soft-deleted clients are
--     retained, so their accounts remain valid history);
--   * a composite unique key on (account_id, client_id) so a future transaction row can prove
--     "this account belongs to this client" with a single referential check;
--   * triggers that forbid hard deletion and forbid changing an account's identity/ownership.
--
-- Account identifiers and client identifiers are preserved verbatim by the Phase 6 migrator;
-- this migration only defines the target shape.
--
-- The Account Management source schema recorded the same invariants:
--   bank_account(account_id, client_id, account_type, account_status, opening_date,
--                initial_deposit, currency, branch_id, created_at, deleted_at, record_version)
--   ck_bank_account_initial_deposit (initial_deposit >= 0)
--   ck_bank_account_currency       (currency = 'SGD')
--   ck_bank_account_deleted        (deleted_at IS NULL OR deleted_at >= created_at)

CREATE TABLE bank_account (
    account_id UUID NOT NULL,
    client_id UUID NOT NULL,
    -- Legal-entity column retained as defense in depth (isolation is enforced by deployment).
    legal_entity_id VARCHAR(64) NOT NULL,
    account_type VARCHAR(40) NOT NULL,
    account_status VARCHAR(30) NOT NULL,
    opening_date DATE NOT NULL,
    initial_deposit NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    branch_id VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ,
    record_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT pk_bank_account PRIMARY KEY (account_id),
    CONSTRAINT uq_bank_account_id_client UNIQUE (account_id, client_id),
    CONSTRAINT uq_bank_account_entity_client UNIQUE (legal_entity_id, account_id),
    -- Referential ownership: the account's client must exist in the same legal entity. The
    -- referenced key is the client's entity-scoped natural key, and soft-deleted clients are
    -- retained, so historical accounts are never orphaned.
    CONSTRAINT fk_bank_account_client FOREIGN KEY (legal_entity_id, client_id)
        REFERENCES client (legal_entity_id, client_id),
    CONSTRAINT ck_bank_account_initial_deposit CHECK (initial_deposit >= 0),
    CONSTRAINT ck_bank_account_currency CHECK (currency = 'SGD'),
    CONSTRAINT ck_bank_account_deleted CHECK (deleted_at IS NULL OR deleted_at >= created_at),
    CONSTRAINT ck_bank_account_record_version CHECK (record_version >= 0),
    CONSTRAINT ck_bank_account_identity_not_blank CHECK (
        btrim(account_type) <> ''
        AND btrim(account_status) <> ''
        AND btrim(currency) <> ''
        AND btrim(branch_id) <> ''
    )
);

-- Active-account lookups by client mirror the source index exactly.
CREATE INDEX ix_bank_account_client_active
    ON bank_account (client_id, account_id)
    WHERE deleted_at IS NULL;

-- Legal-entity-scoped active-account lookups.
CREATE INDEX ix_bank_account_entity_client_active
    ON bank_account (legal_entity_id, client_id)
    WHERE deleted_at IS NULL;

COMMENT ON TABLE bank_account IS
    'Client Management-owned bank-account records; soft-deleted via deleted_at and never hard-deleted.';
COMMENT ON COLUMN bank_account.client_id IS
    'Preserved Account Management client identifier; foreign key to client(legal_entity_id, client_id).';
COMMENT ON COLUMN bank_account.record_version IS
    'JPA optimistic-lock version preserved across the account migration.';

-- Account-scoped audit intent. The standalone Account service recorded account mutations in an
-- `audit_outbox` that also served as the account-creation idempotency record. Client Management
-- keeps a dedicated, account-scoped outbox so account audit intent commits in the same database
-- transaction as the account mutation without colliding with client audit rows.
CREATE TABLE account_audit_outbox (
    event_id UUID NOT NULL,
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
    next_attempt_at TIMESTAMPTZ,
    last_error_category VARCHAR(40),
    failed_at TIMESTAMPTZ,
    redrive_count INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT pk_account_audit_outbox PRIMARY KEY (event_id),
    -- Preserves the Account Management idempotency key: one creation per (operation, action, actor).
    CONSTRAINT uq_account_audit_outbox_operation_action_actor UNIQUE (operation_id, action, actor_id),
    CONSTRAINT ck_account_audit_outbox_delivery_status CHECK (
        delivery_status IN ('PENDING', 'DELIVERED', 'FAILED')
    ),
    CONSTRAINT ck_account_audit_outbox_attempts CHECK (attempts >= 0),
    CONSTRAINT ck_account_audit_outbox_redrive_count CHECK (redrive_count >= 0),
    CONSTRAINT ck_account_audit_outbox_identity_not_blank CHECK (
        btrim(operation_id) <> ''
        AND btrim(correlation_id) <> ''
        AND btrim(actor_id) <> ''
        AND btrim(action) <> ''
        AND btrim(outcome) <> ''
    ),
    CONSTRAINT ck_account_audit_outbox_delivery_state CHECK (
        (delivery_status = 'DELIVERED' AND delivered_at IS NOT NULL)
        OR (delivery_status <> 'DELIVERED' AND delivered_at IS NULL)
    )
);

CREATE INDEX ix_account_audit_outbox_pending
    ON account_audit_outbox (next_attempt_at, occurred_at)
    WHERE delivery_status = 'PENDING';

CREATE INDEX ix_account_audit_outbox_account
    ON account_audit_outbox (account_id, occurred_at DESC);

COMMENT ON TABLE account_audit_outbox IS
    'Append-only account audit intent delivered through the existing User Management audit path.';

-- Reservation-commit intent: the standalone Account service persisted a durable command in the
-- same transaction as the account row so lifecycle reservations were always resolved after a
-- successful account creation. Client Management preserves that atomic intent locally.
CREATE TABLE account_reservation_commit_outbox (
    command_id UUID NOT NULL,
    reservation_id UUID NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    completed_at TIMESTAMPTZ,
    attempts INTEGER NOT NULL DEFAULT 0,
    CONSTRAINT pk_account_reservation_commit_outbox PRIMARY KEY (command_id),
    CONSTRAINT uq_account_reservation_commit_outbox_reservation UNIQUE (reservation_id),
    CONSTRAINT ck_account_reservation_commit_outbox_attempts CHECK (attempts >= 0)
);

CREATE INDEX ix_account_reservation_commit_outbox_pending
    ON account_reservation_commit_outbox (created_at)
    WHERE completed_at IS NULL;

COMMENT ON TABLE account_reservation_commit_outbox IS
    'Durable reservation-commit intent written in the same transaction as account creation.';

-- Guardrails: accounts are never hard-deleted, and an account's identity/ownership never changes.
CREATE FUNCTION reject_bank_account_delete() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'bank_account is never hard-deleted; soft-delete via deleted_at'
        USING ERRCODE = '23000';
END;
$$;

CREATE FUNCTION reject_bank_account_identity_change() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.account_id <> OLD.account_id
        OR NEW.client_id <> OLD.client_id
        OR NEW.legal_entity_id <> OLD.legal_entity_id THEN
        RAISE EXCEPTION 'bank_account identity and ownership are immutable'
            USING ERRCODE = '23000';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER bank_account_no_hard_delete
    BEFORE DELETE ON bank_account
    FOR EACH ROW EXECUTE FUNCTION reject_bank_account_delete();

CREATE TRIGGER bank_account_identity_immutable
    BEFORE UPDATE ON bank_account
    FOR EACH ROW EXECUTE FUNCTION reject_bank_account_identity_change();
