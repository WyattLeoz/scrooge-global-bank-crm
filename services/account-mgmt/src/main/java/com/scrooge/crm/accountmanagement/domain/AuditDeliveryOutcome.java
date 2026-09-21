package com.scrooge.crm.accountmanagement.domain;

/** How User Management classified one canonical audit delivery attempt. */
public enum AuditDeliveryOutcome {
	ACCEPTED, ALREADY_PRESENT, RETRYABLE_FAILURE, PERMANENT_FAILURE, INTEGRITY_CONFLICT;

	public boolean delivered() {
		return this == ACCEPTED || this == ALREADY_PRESENT;
	}
}
