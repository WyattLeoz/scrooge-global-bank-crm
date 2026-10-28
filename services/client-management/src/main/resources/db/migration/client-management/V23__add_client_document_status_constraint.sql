ALTER TABLE client_document
    ADD CONSTRAINT ck_client_document_status
    CHECK (status IN ('PENDING', 'READ', 'PROCESSED', 'FAILED', 'UNSUPPORTED', 'REJECTED'));
