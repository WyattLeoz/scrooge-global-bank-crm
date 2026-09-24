package com.scrooge.crm.accountmanagement.domain;
public interface AuditDeliveryPort {
	AuditDeliveryOutcome deliver(AuditOutbox event);
}
