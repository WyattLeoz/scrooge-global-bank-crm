-- Documents are now read by a model into fixed fields, and checked against the checklist by rules in code
-- (DocumentChecks), worked out each time they are shown. The text read off a document is no longer kept.
ALTER TABLE attachment_reading DROP COLUMN excerpt;
ALTER TABLE attachment_reading DROP COLUMN fields_json;
ALTER TABLE attachment_reading
    ADD COLUMN kind            VARCHAR(30),
    -- The fields the model read, as JSON: kind, names, address, dates, transactions, where each was found.
    -- Never an identity number.
    ADD COLUMN extraction_json TEXT,
    ADD COLUMN model           VARCHAR(200),
    -- How each check came out when the document was read, as JSON {rule: PASS|FAIL|UNKNOWN}: no values, for the
    -- lake. The case page works the checks out again each time it shows them.
    ADD COLUMN check_outcomes  TEXT,
    ADD CONSTRAINT ck_attachment_reading_kind CHECK (kind IS NULL OR kind IN ('ID_CARD', 'PASSPORT', 'UTILITY_BILL',
        'BANK_STATEMENT', 'CARD_STATEMENT', 'TELCO_STATEMENT', 'TENANCY_AGREEMENT', 'MARRIAGE_CERTIFICATE', 'DEED_POLL', 'OTHER',
        'UNREADABLE'));
-- Readings from before have no fields to check; the agent can read those attachments again.
