-- Expand: where an audited action came from (AI_PROPOSED for a case opened from an AI proposal, AI_MODEL or
-- STANDARD_REPLY for a reply draft) and a short outcome code, such as a document check's result. Both nullable;
-- the previous release neither maps nor writes them, and its rows publish exactly as before.
ALTER TABLE audit_outbox
    ADD COLUMN origin      VARCHAR(40),
    ADD COLUMN reason_code VARCHAR(80);
