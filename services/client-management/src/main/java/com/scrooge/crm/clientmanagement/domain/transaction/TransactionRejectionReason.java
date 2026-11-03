package com.scrooge.crm.clientmanagement.domain.transaction;

/**
 * Stable record-level rejection categories for imported transactions. Stored rejections keep the
 * name, so a value is never removed while rejections may hold it. File-level failures are
 * {@code BankFileFailureCategory} instead.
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
    INVALID_ENUM_VALUE,
    /** A field is present but cannot be read: an identifier that is not a UUID, or an unreadable instant. */
    INVALID_FIELD_FORMAT,
    /** A bank file line that is not a CSV v1 record: the wrong number of fields, a quote, or too long. */
    MALFORMED_LINE
}
