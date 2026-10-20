CREATE TABLE verification_evidence_reference (
    reference_id UUID PRIMARY KEY,
    legal_entity_id VARCHAR(64) NOT NULL,
    client_id UUID NOT NULL,
    profile_version BIGINT NOT NULL CHECK (profile_version >= 0),
    review_method VARCHAR(32) NOT NULL CHECK (review_method IN ('IN_PERSON', 'EXISTING_REVIEW_RECORD')),
    evidence_reference VARCHAR(120) NOT NULL CHECK (evidence_reference ~ '^[A-Za-z0-9_.:-]{1,120}$'),
    CONSTRAINT uq_verification_reference UNIQUE (legal_entity_id, review_method, evidence_reference),
    CONSTRAINT uq_verification_reference_binding UNIQUE
        (reference_id, legal_entity_id, client_id, profile_version, review_method, evidence_reference),
    CONSTRAINT fk_verification_reference_client FOREIGN KEY (legal_entity_id, client_id)
        REFERENCES client (legal_entity_id, client_id)
);

CREATE TABLE verification_review (
    review_sequence BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    review_id UUID NOT NULL UNIQUE,
    reference_id UUID NOT NULL,
    legal_entity_id VARCHAR(64) NOT NULL,
    client_id UUID NOT NULL,
    profile_version BIGINT NOT NULL CHECK (profile_version >= 0),
    review_method VARCHAR(32) NOT NULL,
    evidence_reference VARCHAR(120) NOT NULL,
    result VARCHAR(16) NOT NULL CHECK (result IN ('PASSED', 'FAILED')),
    reason_code VARCHAR(40) NOT NULL,
    identity_evidence_reviewed BOOLEAN NOT NULL,
    name_matches BOOLEAN NOT NULL,
    date_of_birth_matches BOOLEAN NOT NULL,
    attested BOOLEAN NOT NULL CHECK (attested),
    reviewed_by VARCHAR(100) NOT NULL,
    reviewed_at TIMESTAMPTZ NOT NULL,
    idempotency_key UUID NOT NULL,
    CONSTRAINT uq_verification_review_retry UNIQUE (legal_entity_id, reviewed_by, idempotency_key),
    CONSTRAINT fk_verification_review_reference FOREIGN KEY
        (reference_id, legal_entity_id, client_id, profile_version, review_method, evidence_reference)
        REFERENCES verification_evidence_reference
        (reference_id, legal_entity_id, client_id, profile_version, review_method, evidence_reference),
    CONSTRAINT ck_verification_review_findings CHECK (
        (result = 'PASSED' AND reason_code = 'MANUAL_REVIEW_PASSED'
            AND identity_evidence_reviewed AND name_matches AND date_of_birth_matches)
        OR (result = 'FAILED' AND reason_code IN ('IDENTITY_MISMATCH', 'INSUFFICIENT_EVIDENCE', 'REVIEW_INCOMPLETE')
            AND NOT (identity_evidence_reviewed AND name_matches AND date_of_birth_matches))
    )
);

CREATE INDEX ix_verification_review_history
    ON verification_review (legal_entity_id, client_id, reviewed_at DESC, review_sequence DESC);

-- Match the append-only audit history convention. No application UPDATE/DELETE path is provided.
CREATE FUNCTION prevent_verification_history_mutation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Verification history is immutable';
END;
$$;

CREATE TRIGGER verification_review_immutable BEFORE UPDATE OR DELETE ON verification_review
    FOR EACH ROW EXECUTE FUNCTION prevent_verification_history_mutation();
CREATE TRIGGER verification_reference_immutable BEFORE UPDATE OR DELETE ON verification_evidence_reference
    FOR EACH ROW EXECUTE FUNCTION prevent_verification_history_mutation();
