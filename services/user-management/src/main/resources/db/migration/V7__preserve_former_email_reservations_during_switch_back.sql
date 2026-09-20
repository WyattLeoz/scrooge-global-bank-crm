-- A pending verification may temporarily claim a former address already retained
-- by the same user.  On expiry or provider rejection that row must be restored,
-- not deleted with an ordinary newly-created pending reservation.
ALTER TABLE crm_email_reservation
    ADD COLUMN retained_before_pending BOOLEAN NOT NULL DEFAULT FALSE;
