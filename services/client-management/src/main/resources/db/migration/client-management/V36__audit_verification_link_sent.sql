-- Sending a client an identity verification link is audited (VERIFICATION_LINK_SENT, 22 characters).
-- Widening a VARCHAR is a catalogue change with no table rewrite, and widening the allowed actions, as
-- V25 did for notes, keeps every value the previous release writes valid.
ALTER TABLE audit_event ALTER COLUMN action TYPE VARCHAR(32);
ALTER TABLE audit_event DROP CONSTRAINT ck_audit_event_action;
ALTER TABLE audit_event ADD CONSTRAINT ck_audit_event_action CHECK (
    action IN ('CREATE', 'READ', 'UPDATE', 'DELETE', 'VERIFY', 'NOTE_ADDED', 'NOTE_UPDATED', 'NOTE_DELETED',
        'VERIFICATION_LINK_SENT')
);
