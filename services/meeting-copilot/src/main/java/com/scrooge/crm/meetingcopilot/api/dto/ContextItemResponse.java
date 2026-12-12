package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import java.time.Instant;
import java.util.UUID;

/**
 * One selected context item, as the Agent inspects a snapshot. {@code superseded} marks a row that a newer fetch of
 * the same source replaced: still readable (an earlier answer may have cited it), but no longer part of the context.
 */
public record ContextItemResponse(
        UUID id, SourceKind sourceKind, String sourceRef, Instant occurredAt, String content, int ordinal, String title, String sourceUrl,
        boolean superseded) {

    public static ContextItemResponse from(ContextItem item, boolean superseded) {
        return new ContextItemResponse(item.id(), item.sourceKind(), item.sourceRef(), item.occurredAt(),
                item.content(), item.ordinal(), item.title(), item.sourceUrl(), superseded);
    }
}
