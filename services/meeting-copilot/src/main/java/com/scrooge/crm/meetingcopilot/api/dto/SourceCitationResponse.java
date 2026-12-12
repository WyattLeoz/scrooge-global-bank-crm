package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.time.Instant;
import java.util.UUID;

/**
 * One source cited by a chat reply - a clean citation chip (provider icon +
 * title + timestamp), never a raw {@code [SOURCE_KIND ref]} tag or an
 * internal id in the user-facing text. {@code sourceUrl} is null unless the
 * originating adapter had a genuine deep link to give.
 *
 * <p>{@code contextItemId} names the exact gathered row the reply relied on. A re-fetched source has several rows
 * with the same {@code sourceId}, so the id - not the source - is what a preview must match on.
 */
public record SourceCitationResponse(
        UUID contextItemId, SourceKind sourceType, String sourceId, String title, Instant timestamp, String sourceUrl) {

    public static SourceCitationResponse from(ContextItem item) {
        return new SourceCitationResponse(
                item.id(), item.sourceKind(), item.sourceRef(), item.title(), item.occurredAt(), item.sourceUrl());
    }
}
