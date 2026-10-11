package com.scrooge.crm.meetingcopilot.api.dto;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshot;
import com.scrooge.crm.meetingcopilot.domain.context.SupersessionPolicy;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A meeting's context snapshot plus the items selected into it. Every row is listed, superseded ones flagged;
 * {@code itemCount} and {@code budgetUsed} describe only the live rows, so a source fetched twice counts once.
 */
public record ContextSnapshotResponse(
        UUID id, UUID meetingId, Instant builtAt, int itemCount, int budgetUsed, List<ContextItemResponse> items) {

    private static final SupersessionPolicy SUPERSESSION = new SupersessionPolicy();

    public static ContextSnapshotResponse from(MeetingContextSnapshot snapshot, List<ContextItem> items) {
        Set<UUID> superseded = SUPERSESSION.supersededIds(items);
        List<ContextItem> live = items.stream().filter(item -> !superseded.contains(item.id())).toList();
        return new ContextSnapshotResponse(
                snapshot.id(), snapshot.meetingId(), snapshot.builtAt(), live.size(),
                live.stream().mapToInt(item -> item.content().length()).sum(),
                items.stream().map(item -> ContextItemResponse.from(item, superseded.contains(item.id()))).toList());
    }

    /** No context gathered yet - the conversation hasn't started, not an error. */
    public static ContextSnapshotResponse empty(UUID meetingId) {
        return new ContextSnapshotResponse(null, meetingId, null, 0, 0, List.of());
    }
}
