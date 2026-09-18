package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.session.*;

/**
 * Delivery to the final, immutable audit store.
 *
 * <p>The outbox is a delivery journal; this port leads to the record that carries the
 * project-lifetime history. Implementations must be <b>idempotent on the event
 * ID</b>: accept the first event, report an identical retry as
 * {@link AuditDeliveryOutcome#ALREADY_PRESENT}, and refuse to replace that
 * identifier with different content. An implementation that overwrites would let a
 * retry rewrite history, which is the one thing an audit store must not permit.
 *
 * <p>No provider type appears in this signature, and implementations never sanitise:
 * an {@link AuditEvent} is already sanitised by construction, because
 * {@link AuditPayload} can only be built from {@link AuditField} values.
 *
 * <p>Implementations report failure by return value rather than by exception, so the
 * dispatcher can tell a retryable outage from a terminal conflict without parsing
 * provider exceptions.
 */
public interface AuditPort {

    AuditDeliveryOutcome deliver(AuditEvent event);
}
