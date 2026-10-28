-- Add ONBOARDING_MAGIC_LINK to email_event event_type check constraint.

ALTER TABLE email_event
    DROP CONSTRAINT IF EXISTS ck_email_event_type;

ALTER TABLE email_event
    ADD CONSTRAINT ck_email_event_type CHECK (
        event_type IN (
            'CLIENT_CREATED',
            'VERIFICATION_CHANGED',
            'PROFILE_UPDATED',
            'CLIENT_DELETED',
            'ACCOUNT_CREATED',
            'ACCOUNT_DELETED',
            'ONBOARDING_MAGIC_LINK'
        )
    );

COMMENT ON CONSTRAINT ck_email_event_type ON email_event IS
    'Client, account, and client onboarding notification categories.';
