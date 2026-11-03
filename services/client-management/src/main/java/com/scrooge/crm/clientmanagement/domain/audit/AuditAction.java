package com.scrooge.crm.clientmanagement.domain.audit;

public enum AuditAction {
    CREATE,
    READ,
    UPDATE,
    DELETE,
    VERIFY,
    NOTE_ADDED,
    NOTE_UPDATED,
    NOTE_DELETED,
    /** An Agent sent the client an identity verification (upload) link. */
    VERIFICATION_LINK_SENT,
    /** An Agent marked a reminder about a client done, snoozed it, or opened it again. */
    REMINDER_COMPLETED,
    REMINDER_SNOOZED,
    REMINDER_REOPENED,
    /** An Admin erased the client's personal data (GDPR Art. 17); the event carries IDs only. */
    ERASE
}
