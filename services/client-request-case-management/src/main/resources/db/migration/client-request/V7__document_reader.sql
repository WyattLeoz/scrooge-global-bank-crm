-- Attachments are copied into the documents bucket and read by the document reader Lambda
-- (services/document-reader). The key is where the file is kept; null while it is only in Gmail.
ALTER TABLE case_attachment ADD COLUMN stored_key VARCHAR(300);

-- READING: sent to the reader, no result yet.
ALTER TABLE attachment_reading DROP CONSTRAINT ck_attachment_reading_status;
ALTER TABLE attachment_reading ADD CONSTRAINT ck_attachment_reading_status
    CHECK (status IN ('READING', 'READ', 'UNSUPPORTED', 'UNREADABLE', 'FAILED'));
