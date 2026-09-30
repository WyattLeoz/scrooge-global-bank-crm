package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.time.Instant;

/**
 * One source cited by a chat reply - a clean citation chip (provider icon +
 * title + timestamp), never a raw {@code [SOURCE_KIND ref]} tag or an
 * internal id in the user-facing text. {@code sourceUrl} is null unless the
 * originating adapter had a genuine deep link to give.
 */
public record SourceCitationResponse(SourceKind sourceType, String sourceId, String title, Instant timestamp, String sourceUrl) {

    public static SourceCitationResponse from(ContextItem item) {
        return new SourceCitationResponse(item.sourceKind(), item.sourceRef(), item.title(), item.occurredAt(), item.sourceUrl());
    }
}
