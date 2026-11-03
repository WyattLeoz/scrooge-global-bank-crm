-- Marking a reminder done, snoozing it or opening it again is audited (REMINDER_COMPLETED, REMINDER_SNOOZED,
-- REMINDER_REOPENED; at most 18 characters, within the VARCHAR(32) V36 set). Widening the allowed actions keeps
-- every value the previous release writes valid.
ALTER TABLE audit_event DROP CONSTRAINT ck_audit_event_action;
ALTER TABLE audit_event ADD CONSTRAINT ck_audit_event_action CHECK (
    action IN ('CREATE', 'READ', 'UPDATE', 'DELETE', 'VERIFY', 'NOTE_ADDED', 'NOTE_UPDATED', 'NOTE_DELETED',
        'VERIFICATION_LINK_SENT', 'REMINDER_COMPLETED', 'REMINDER_SNOOZED', 'REMINDER_REOPENED')
);
