-- User Management baseline schema.
--
-- This service owns this schema exclusively. No other service reads or writes it;
-- cross-service access goes through the authorisation-check API instead.
--
-- Two tables, matching the two authorities named in the spec:
--   crm_user    - authoritative for CRM role and account status
--   crm_session - authoritative for individual CRM session validity
-- Cognito remains authoritative for credentials and MFA and appears here only as
-- an opaque subject reference.

CREATE TABLE crm_user (
    -- Stable CRM user ID. Server-assigned, never derived from email, never reused.
    -- This is the identifier other domains hold as a reference.
    id              UUID         NOT NULL,

    -- Cognito subject. Nullable because an invited user exists in Aurora before
    -- Cognito provisioning completes, which is also the partial-failure window.
    cognito_sub     VARCHAR(255),

    first_name      VARCHAR(50)  NOT NULL,
    last_name       VARCHAR(50)  NOT NULL,

    -- Login identifier. Stored as entered for display; uniqueness and lookup use
    -- email_normalized so that Alice@bank.com and alice@bank.com are one login.
    email           VARCHAR(255) NOT NULL,
    email_normalized VARCHAR(255) NOT NULL,

    role            VARCHAR(20)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,

    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    deleted_at      TIMESTAMPTZ,

    -- Optimistic locking. The spec requires sensitive writes to be ordered against
    -- concurrent role and status changes; a bare read-then-write in one transaction
    -- is explicitly called out as insufficient.
    version         BIGINT       NOT NULL DEFAULT 0,

    CONSTRAINT pk_crm_user PRIMARY KEY (id),
    CONSTRAINT uq_crm_user_cognito_sub UNIQUE (cognito_sub),
    CONSTRAINT ck_crm_user_role   CHECK (role IN ('ROOT_ADMIN', 'ADMIN', 'AGENT')),
    CONSTRAINT ck_crm_user_status CHECK (status IN ('PENDING', 'ACTIVE', 'DISABLED', 'DELETED')),
    -- Deletion is soft. A DELETED row keeps its identity and audit attribution,
    -- and keeps its email reserved; deleted_at and status must agree.
    CONSTRAINT ck_crm_user_deleted_consistent
        CHECK ((status = 'DELETED') = (deleted_at IS NOT NULL))
);

-- Exactly one Root Admin can ever exist. Enforced by the database rather than by
-- application logic so that concurrent bootstrap attempts cannot both succeed.
CREATE UNIQUE INDEX uq_crm_user_single_root
    ON crm_user ((role))
    WHERE role = 'ROOT_ADMIN';

-- Email reservation. Application-wide, case-insensitive, and deliberately NOT
-- filtered on status: disabled and soft-deleted accounts keep their reservation,
-- so this one constraint implements the whole no-reuse policy.
CREATE UNIQUE INDEX uq_crm_user_email_normalized
    ON crm_user (email_normalized);

CREATE INDEX ix_crm_user_status ON crm_user (status);

-- Previously-verified addresses stay reserved after an email change, so a former
-- address can never be assigned to another user. Separate from crm_user because a
-- user accumulates many historical addresses over time.
CREATE TABLE crm_email_reservation (
    email_normalized VARCHAR(255) NOT NULL,
    user_id          UUID         NOT NULL,
    reserved_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_crm_email_reservation PRIMARY KEY (email_normalized),
    CONSTRAINT fk_crm_email_reservation_user FOREIGN KEY (user_id) REFERENCES crm_user (id)
);

-- Authoritative CRM session state.
--
-- This table exists because Cognito cannot serve as the session authority: its
-- revocation is enforced only at its own endpoints, so a revoked or disabled
-- user's unexpired access token still passes local JWT validation. Session
-- validity is decided here, on every protected request.
CREATE TABLE crm_session (
    -- Server-generated session ID, carried in the access token as a custom claim.
    -- Deliberately NOT Cognito's origin_jti, which AWS documents only as a
    -- revocation identifier and whose behaviour under refresh-token rotation is
    -- undocumented.
    id                UUID         NOT NULL,
    user_id           UUID         NOT NULL,

    -- Anchors the 8-hour absolute deadline. Taken from the token's auth_time so
    -- that a refresh cannot extend it.
    authenticated_at  TIMESTAMPTZ  NOT NULL,

    -- Anchors the 30-minute inactivity deadline. Advanced only by a request that
    -- is BOTH on an activity-eligible endpoint AND carries the user-initiated
    -- header. Never advanced by token refresh.
    last_activity_at  TIMESTAMPTZ  NOT NULL,

    status            VARCHAR(20)  NOT NULL,
    terminated_at     TIMESTAMPTZ,
    termination_reason VARCHAR(40),

    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_crm_session PRIMARY KEY (id),
    CONSTRAINT fk_crm_session_user FOREIGN KEY (user_id) REFERENCES crm_user (id),
    CONSTRAINT ck_crm_session_status CHECK (status IN ('ACTIVE', 'TERMINATED')),
    CONSTRAINT ck_crm_session_terminated_consistent
        CHECK ((status = 'TERMINATED') = (terminated_at IS NOT NULL))
);

-- Supports account-wide termination: password change, email activation, disable,
-- delete and MFA recovery all terminate every ACTIVE session for one user.
CREATE INDEX ix_crm_session_user_active
    ON crm_session (user_id)
    WHERE status = 'ACTIVE';
