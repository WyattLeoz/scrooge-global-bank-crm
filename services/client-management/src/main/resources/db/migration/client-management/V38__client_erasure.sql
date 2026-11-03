-- GDPR erasure (Art. 17). An Admin erases a client: the client row stays as a soft-deleted tombstone
-- with its personal data replaced, and erased_at records when. The audit trail keeps IDs only
-- (Art. 17(3)(b) and (e): records the bank must keep), so the client's own audit events stay, but the
-- encrypted before/after values they hold are replaced, and so are the encrypted addresses of the
-- emails sent to the client.
--
-- Everything is additive for the previous release: erased_at is nullable and unread by it, ERASE is a
-- new allowed action it never writes, and the append-only triggers behave exactly as before unless a
-- transaction sets crm.client_erasure, which only the erasure does (SET LOCAL, so it ends with the
-- transaction). Even then only the encrypted payload columns may change; the rows can't be deleted.

ALTER TABLE client ADD COLUMN erased_at TIMESTAMPTZ;

ALTER TABLE client ADD CONSTRAINT ck_client_erasure CHECK (
    erased_at IS NULL OR (lifecycle = 'DELETED' AND nric_hmac IS NULL)
);

COMMENT ON COLUMN client.erased_at IS
    'Null unless the client was erased; then the row is a tombstone whose personal data has been replaced.';

ALTER TABLE audit_event DROP CONSTRAINT ck_audit_event_action;
ALTER TABLE audit_event ADD CONSTRAINT ck_audit_event_action CHECK (
    action IN ('CREATE', 'READ', 'UPDATE', 'DELETE', 'VERIFY', 'NOTE_ADDED', 'NOTE_UPDATED', 'NOTE_DELETED',
        'VERIFICATION_LINK_SENT', 'REMINDER_COMPLETED', 'REMINDER_SNOOZED', 'REMINDER_REOPENED', 'ERASE')
);

CREATE FUNCTION audit_event_append_only_except_erasure() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND current_setting('crm.client_erasure', true) = 'on'
        AND NEW.event_id = OLD.event_id
        AND NEW.correlation_id = OLD.correlation_id
        AND NEW.legal_entity_id = OLD.legal_entity_id
        AND NEW.actor_id = OLD.actor_id
        AND NEW.client_id = OLD.client_id
        AND NEW.action = OLD.action
        AND NEW.outcome = OLD.outcome
        AND NEW.occurred_at = OLD.occurred_at THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = '23000';
END;
$$;

CREATE FUNCTION email_recipient_append_only_except_erasure() RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND current_setting('crm.client_erasure', true) = 'on'
        AND NEW.recipient_id = OLD.recipient_id
        AND NEW.email_event_id = OLD.email_event_id THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION '% is append-only', TG_TABLE_NAME USING ERRCODE = '23000';
END;
$$;

DROP TRIGGER audit_event_append_only ON audit_event;
CREATE TRIGGER audit_event_append_only
    BEFORE UPDATE OR DELETE ON audit_event
    FOR EACH ROW EXECUTE FUNCTION audit_event_append_only_except_erasure();

DROP TRIGGER email_recipient_append_only ON email_recipient;
CREATE TRIGGER email_recipient_append_only
    BEFORE UPDATE OR DELETE ON email_recipient
    FOR EACH ROW EXECUTE FUNCTION email_recipient_append_only_except_erasure();
