package com.scrooge.crm.engagementoutreach.api.dto;

import com.scrooge.crm.engagementoutreach.domain.history.TimelineEntry;
import com.scrooge.crm.engagementoutreach.domain.history.TimelineType;
import java.time.Instant;
import java.util.UUID;

public record TimelineEntryResponse(TimelineType type, Instant at, UUID refId, String title, String detail) {

    public static TimelineEntryResponse from(TimelineEntry entry) {
        return new TimelineEntryResponse(entry.type(), entry.at(), entry.refId(), entry.title(), entry.detail());
    }
}
