package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.session.*;

public enum AuditOutboxStatus {
    PENDING,
    CLAIMED,
    DELIVERED,
    FAILED
}
