-- Generated-document and source-reference tables (Feature 5).

CREATE TABLE generated_document (
    id           UUID         NOT NULL,
    meeting_id   UUID         NOT NULL,
    -- Groups every document produced by one generation run, giving the API's
    -- "meeting pack" (GET .../meeting-packs/{packId}) an identity distinct
    -- from any single document inside it.
    pack_id      UUID         NOT NULL,

    kind         VARCHAR(30)  NOT NULL,
    status       VARCHAR(30)  NOT NULL,
    -- Regeneration creates a new version rather than overwriting an Agent's
    -- edit - it must never silently overwrite a reviewed draft. Starts at 1.
    version      INTEGER      NOT NULL DEFAULT 1,
    body         TEXT         NOT NULL,

    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_generated_document PRIMARY KEY (id),
    CONSTRAINT fk_generated_document_meeting FOREIGN KEY (meeting_id) REFERENCES meeting (id),
    CONSTRAINT ck_generated_document_kind CHECK (kind IN (
        'MEETING_BRIEF', 'TALKING_POINTS', 'FOLLOW_UP_EMAIL',
        'CLIENT_RECAP', 'ACTION_ITEM_SUMMARY', 'PROPOSAL_OUTLINE')),
    CONSTRAINT ck_generated_document_status CHECK (status IN (
        'NOT_GENERATED', 'GENERATING', 'READY_FOR_REVIEW',
        'NEEDS_REVIEW', 'APPROVED', 'GENERATION_FAILED')),
    CONSTRAINT ck_generated_document_version CHECK (version >= 1)
);

CREATE INDEX ix_generated_document_pack ON generated_document (pack_id);
CREATE INDEX ix_generated_document_meeting ON generated_document (meeting_id);

CREATE TABLE source_reference (
    id                UUID         NOT NULL,
    document_id       UUID         NOT NULL,
    context_item_id   UUID         NOT NULL,

    -- Denormalized from context_item, deliberately: a snapshot can be
    -- superseded by a later regeneration, but a document's provenance must
    -- survive that. Invariant 3 (traceability) does not get to depend on the
    -- source row still being the current one.
    source_kind       VARCHAR(30)  NOT NULL,
    source_ref        VARCHAR(255) NOT NULL,
    occurred_at       TIMESTAMPTZ  NOT NULL,

    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_source_reference PRIMARY KEY (id),
    CONSTRAINT fk_source_reference_document FOREIGN KEY (document_id) REFERENCES generated_document (id),
    CONSTRAINT fk_source_reference_context_item FOREIGN KEY (context_item_id) REFERENCES context_item (id)
);

CREATE INDEX ix_source_reference_document ON source_reference (document_id);
