package com.scrooge.crm.meetingcopilot.domain.transaction;

/**
 * What kind of movement a transaction was, in the transaction service's own words. Deliberately not
 * "credit/debit": that would be this module re-interpreting a vocabulary the source owns.
 */
public enum TransactionType {
    DEPOSIT,
    WITHDRAWAL
}
