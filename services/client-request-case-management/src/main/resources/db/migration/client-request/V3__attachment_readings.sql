-- What was read from each attachment (Amazon Textract), so an agent sees the key fields and which
-- checklist item a file probably satisfies. NRIC/FIN numbers are stored masked. One row per
-- attachment; reading again replaces it.
CREATE TABLE attachment_reading (
    attachment_id         UUID PRIMARY KEY,
    status                VARCHAR(20)  NOT NULL,
    document_type         VARCHAR(20),
    -- A checklist code (e.g. IDENTITY_DOCUMENT) the agent may accept; never applied automatically.
    suggested_requirement VARCHAR(50),
    -- JSON array of {label, value}.
    fields_json           TEXT         NOT NULL,
    excerpt               TEXT,
    -- Why a file was not read, in fixed wording; null when read.
    detail                VARCHAR(300),
    read_at               TIMESTAMPTZ  NOT NULL,
    CONSTRAINT fk_attachment_reading_attachment FOREIGN KEY (attachment_id) REFERENCES case_attachment (id),
    CONSTRAINT ck_attachment_reading_status CHECK (status IN ('READ', 'UNSUPPORTED', 'UNREADABLE', 'FAILED')),
    CONSTRAINT ck_attachment_reading_type CHECK (document_type IS NULL OR document_type IN ('IDENTITY', 'ADDRESS_PROOF', 'STATEMENT', 'OTHER'))
);
