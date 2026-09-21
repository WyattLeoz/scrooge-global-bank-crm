package com.scrooge.crm.usermanagement.api.dto;

import java.util.UUID;

/** Safe acknowledgement for a newly accepted event or an identical replay. */
public record IngestAuditEventResponse(UUID eventId, String status) {
}
