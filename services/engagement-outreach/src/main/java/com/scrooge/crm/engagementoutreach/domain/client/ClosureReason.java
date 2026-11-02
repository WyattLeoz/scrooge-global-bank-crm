package com.scrooge.crm.engagementoutreach.domain.client;

/**
 * Why a client is closed to outreach. Logging DO_NOT_CONTACT creates one now; the other reasons
 * appear on closures earlier releases created and stay valid on those rows.
 */
public enum ClosureReason {
    DECEASED, ACCOUNT_CLOSED, DO_NOT_CONTACT, CLIENT_DELETED
}
