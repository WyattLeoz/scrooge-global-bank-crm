package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.*;
import com.scrooge.crm.usermanagement.domain.session.*;

import java.util.UUID;

/**
 * No audit outbox record carries the requested event ID.
 *
 * <p>The message carries only the server-minted event ID, never audit content, because an
 * exception handler may log it.
 */
public class AuditEventNotFoundException extends RuntimeException {

    private final UUID eventId;

    public AuditEventNotFoundException(UUID eventId) {
        super("no audit outbox record for event " + eventId);
        this.eventId = eventId;
    }

    public UUID eventId() {
        return eventId;
    }
}
