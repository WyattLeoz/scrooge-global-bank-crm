package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;

public enum AuditOutboxStatus {
    PENDING,
    CLAIMED,
    DELIVERED,
    FAILED
}
