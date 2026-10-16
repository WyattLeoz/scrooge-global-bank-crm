CREATE SCHEMA IF NOT EXISTS client_request;

CREATE SEQUENCE case_number_seq START WITH 1001;

CREATE TABLE request_case (
    id                  UUID PRIMARY KEY,
    case_number         VARCHAR(32)  NOT NULL,
    category            VARCHAR(40)  NOT NULL,
    client_name         VARCHAR(200) NOT NULL,
    client_ref          VARCHAR(100) NOT NULL,
    details             TEXT         NOT NULL,
    -- Set only when a case is created by an external submission; null for manual creation.
    external_request_id VARCHAR(100),
    status              VARCHAR(30)  NOT NULL,
    assigned_agent_id   VARCHAR(100) NOT NULL,
    version             BIGINT       NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL,
    updated_at          TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uq_request_case_case_number UNIQUE (case_number),
    CONSTRAINT ck_request_case_status CHECK (status IN
        ('NEW', 'IN_REVIEW', 'NEEDS_INFORMATION', 'ESCALATED', 'APPROVED', 'REJECTED', 'COMPLETED')),
    CONSTRAINT ck_request_case_category CHECK (category IN
        ('PERSONAL_DETAILS_CHANGE', 'ACCOUNT_APPLICATION', 'TRANSACTION_DISPUTE', 'GENERAL_ENQUIRY'))
);

-- A retried external delivery must never create a second case.
CREATE UNIQUE INDEX uq_request_case_external_request_id
    ON request_case (external_request_id) WHERE external_request_id IS NOT NULL;

CREATE INDEX ix_request_case_agent_status ON request_case (assigned_agent_id, status);

-- A flag is private to the agent who set it; one flag per agent per case.
CREATE TABLE case_flag (
    id         UUID PRIMARY KEY,
    case_id    UUID         NOT NULL,
    agent_id   VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_case_flag_case FOREIGN KEY (case_id) REFERENCES request_case (id),
    CONSTRAINT uq_case_flag_case_agent UNIQUE (case_id, agent_id)
);

-- The timeline. Written in the same transaction as the change it records.
CREATE TABLE case_event (
    id          UUID PRIMARY KEY,
    case_id     UUID         NOT NULL,
    event_type  VARCHAR(30)  NOT NULL,
    actor_id    VARCHAR(100) NOT NULL,
    from_status VARCHAR(30),
    to_status   VARCHAR(30),
    note        TEXT,
    occurred_at TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_case_event_case FOREIGN KEY (case_id) REFERENCES request_case (id)
);

CREATE INDEX ix_case_event_case_occurred ON case_event (case_id, occurred_at);