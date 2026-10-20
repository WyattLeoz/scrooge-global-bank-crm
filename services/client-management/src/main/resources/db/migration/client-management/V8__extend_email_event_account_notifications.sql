-- Phase 2 Task 2.2: consolidate account notifications onto Client Management's existing
-- notification outbox instead of a separate delivery path.
--
-- `account_notification_outbox` (V7) records account mutation intent atomically with the account
-- row but carries no recipient address, so it cannot itself be delivered. This migration widens
-- the `email_event` event-type constraint so the ported account notification intents can be mapped
-- onto the existing email path (`email_event` -> `email_recipient` -> `email_outbox` -> SES) and
-- deduplicated against it. No new delivery mechanism is introduced and no bucket is copied.

ALTER TABLE email_event
    DROP CONSTRAINT ck_email_event_type;

ALTER TABLE email_event
    ADD CONSTRAINT ck_email_event_type CHECK (
        event_type IN (
            'CLIENT_CREATED',
            'VERIFICATION_CHANGED',
            'PROFILE_UPDATED',
            'CLIENT_DELETED',
            'ACCOUNT_CREATED',
            'ACCOUNT_DELETED'
        )
    );

COMMENT ON CONSTRAINT ck_email_event_type ON email_event IS
    'Client and account notification categories. Account categories are the consolidated replacements for the retired Account Management notification path.';
