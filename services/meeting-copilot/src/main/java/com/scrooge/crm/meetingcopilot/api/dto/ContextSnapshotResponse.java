package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** A meeting's context snapshot plus the items selected into it. */
public record ContextSnapshotResponse(
        UUID id, UUID meetingId, Instant builtAt, int itemCount, int budgetUsed, List<ContextItemResponse> items) {

    public static ContextSnapshotResponse from(MeetingContextSnapshot snapshot, List<ContextItem> items) {
        return new ContextSnapshotResponse(
                snapshot.id(), snapshot.meetingId(), snapshot.builtAt(), snapshot.itemCount(), snapshot.budgetUsed(),
                items.stream().map(ContextItemResponse::from).toList());
    }

    /** No context gathered yet - the conversation hasn't started, not an error. */
    public static ContextSnapshotResponse empty(UUID meetingId) {
        return new ContextSnapshotResponse(null, meetingId, null, 0, 0, List.of());
    }
}
