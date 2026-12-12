package com.scrooge.crm.meetingcopilot.domain.transaction;

/** Settlement state of a transaction, as the transaction service reports it. */
public enum TransactionStatus {
    COMPLETED,
    PENDING,
    FAILED
}
