-- Development fixture completion survives user edits and callback cancellation. No source data.
CREATE TABLE development_seed_receipt (
    seed_version VARCHAR(40) NOT NULL,
    fixture_key VARCHAR(120) NOT NULL,
    completed_at TIMESTAMPTZ NOT NULL,
    disposition VARCHAR(24) NOT NULL CHECK (disposition IN ('SEEDED', 'EXISTING_ACTIVITY', 'INELIGIBLE')),
    PRIMARY KEY (seed_version, fixture_key)
);
