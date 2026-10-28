ALTER TABLE client_verification_token DROP CONSTRAINT IF EXISTS fk_token_client;
ALTER TABLE client_document DROP CONSTRAINT IF EXISTS fk_document_client;
ALTER TABLE client DROP CONSTRAINT IF EXISTS uq_client_client_id;
