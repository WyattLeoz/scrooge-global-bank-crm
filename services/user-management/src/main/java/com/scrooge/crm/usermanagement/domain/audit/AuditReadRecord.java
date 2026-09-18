package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.session.*;
import java.time.Instant;
import java.util.UUID;
/** The only final-audit fields permitted to cross the read boundary. */
public record AuditReadRecord(UUID eventId, AuditAction action, AuditOutcome outcome, UUID actorUserId, UUID targetUserId, Instant occurredAt, CorrelationId correlationId) {}
