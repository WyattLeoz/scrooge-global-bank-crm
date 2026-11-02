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
    VERIFICATION_LINK_SENT
}
