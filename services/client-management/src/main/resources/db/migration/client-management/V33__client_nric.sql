-- Clients carry an NRIC/FIN, never in plaintext:
--   nric_ciphertext  AES-256-GCM iv(12)||ciphertext||tag(16) under the client-crypto key, with AAD
--                    'client-nric:v1:<legal_entity_id>:<client_id>' binding it to its row;
--   nric_key_id      the client-crypto key ID it was encrypted under;
--   nric_hmac        lowercase hex HMAC-SHA256 over '<legal_entity_id>:<nric>' under the separate
--                    client-nric-index key, for uniqueness (V34) and for matching a document;
--   nric_last4       the last three digits and check letter, for the masked display *****567A.
-- An identity document's number is kept the same way on client_document: hash, last 4 and the reader's
-- status, never the number itself.
--
-- Everything is additive and nullable, so the previous release keeps inserting and updating clients
-- and documents without these columns. Every existing row is NULL, so the checks validate at once.
-- Making the NRIC/FIN mandatory for live clients is a later release (see the plan).

ALTER TABLE client
    ADD COLUMN nric_ciphertext BYTEA,
    ADD COLUMN nric_key_id VARCHAR(64),
    ADD COLUMN nric_hmac CHAR(64),
    ADD COLUMN nric_last4 CHAR(4);

ALTER TABLE client
    ADD CONSTRAINT ck_client_nric_complete CHECK (
        (nric_ciphertext IS NULL AND nric_key_id IS NULL AND nric_hmac IS NULL AND nric_last4 IS NULL)
        OR (nric_ciphertext IS NOT NULL AND nric_key_id IS NOT NULL AND nric_hmac IS NOT NULL AND nric_last4 IS NOT NULL)
    ),
    ADD CONSTRAINT ck_client_nric_hmac CHECK (nric_hmac IS NULL OR nric_hmac ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT ck_client_nric_last4 CHECK (nric_last4 IS NULL OR nric_last4 ~ '^[0-9]{3}[A-Z]$');

ALTER TABLE client_document
    ADD COLUMN identity_number_hmac CHAR(64),
    ADD COLUMN identity_number_last4 CHAR(4),
    ADD COLUMN identity_number_status VARCHAR(20);

ALTER TABLE client_document
    ADD CONSTRAINT ck_client_document_identity_number_status CHECK (
        identity_number_status IS NULL OR identity_number_status IN ('READ', 'NOT_FOUND', 'INVALID_CHECKSUM')
    ),
    -- A READ number has its hash and last 4; every other status has neither. The IS NOT NULL tests keep a
    -- missing value from making the check unknown, which PostgreSQL would accept.
    ADD CONSTRAINT ck_client_document_identity_number CHECK (
        (identity_number_status = 'READ'
            AND identity_number_hmac IS NOT NULL AND identity_number_hmac ~ '^[0-9a-f]{64}$'
            AND identity_number_last4 IS NOT NULL AND identity_number_last4 ~ '^[0-9]{3}[A-Z]$')
        OR (identity_number_status IS DISTINCT FROM 'READ'
            AND identity_number_hmac IS NULL AND identity_number_last4 IS NULL)
    );

COMMENT ON COLUMN client.nric_ciphertext IS
    'AES-256-GCM NRIC/FIN bound by AAD to this client; nothing decrypts it in the CRM. Never exported.';
COMMENT ON COLUMN client.nric_hmac IS
    'Keyed HMAC-SHA256 of the NRIC/FIN for uniqueness and document matching; not reversible without the key.';
COMMENT ON COLUMN client_document.identity_number_hmac IS
    'Keyed HMAC-SHA256 of the NRIC/FIN read from an identity document; the number itself is never stored.';
