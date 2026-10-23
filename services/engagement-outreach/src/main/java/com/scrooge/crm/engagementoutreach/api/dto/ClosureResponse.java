package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.client.ClientClosure;
import com.scrooge.crm.engagementoutreach.domain.client.ClosureReason;
import java.time.Instant;
import java.util.UUID;

/** A closure, without any client data beyond the id the admin already had. */
public record ClosureResponse(UUID closureId, UUID clientId, ClosureReason reason, String closedBy, Instant closedAt,
        String reopenedBy, Instant reopenedAt) {

    public static ClosureResponse of(ClientClosure c) {
        return new ClosureResponse(c.getClosureId(), c.getClientId(), c.getReason(), c.getClosedBy(), c.getClosedAt(),
                c.getReopenedBy(), c.getReopenedAt());
    }
}
