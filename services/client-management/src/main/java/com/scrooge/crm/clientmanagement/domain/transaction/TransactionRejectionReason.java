package com.scrooge.crm.clientmanagement.domain.transaction;

/**
 * Stable record-level rejection categories for imported transactions. Envelope-level failures are
 * handled separately and never advance a cursor.
 */
public enum TransactionRejectionReason {
    UNKNOWN_CLIENT,
    UNKNOWN_ACCOUNT,
    CLIENT_ACCOUNT_MISMATCH,
    LEGAL_ENTITY_MISMATCH,
    INVALID_MONEY,
    INVALID_CURRENCY,
    CURRENCY_MISMATCH,
    ASSOCIATION_CONFLICT,
    STALE_SOURCE_CHANGE,
    ACCOUNT_DELETED,
    MISSING_REQUIRED_FIELD,
    /** A record carried a value outside the approved enum vocabulary (type or status). */
    INVALID_ENUM_VALUE
}
