package com.scrooge.crm.meetingcopilot.domain.generation;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Everything {@link DocumentGenerationPort} needs to draft one document:
 * which kind, the meeting it is for, the bounded context selected for it,
 * and (for a follow-up) the agent's own post-meeting notes.
 *
 * <p>{@link #items} carries persisted {@link ContextItem} rows (not
 * {@code SelectedContextItem}) because the caller already has real item IDs
 * to trace {@code SourceReference} rows back to. {@link #notes} is agent-
 * authored text, not a retrieved record - it has nothing to trace back to,
 * so it never becomes a {@code SourceReference}. Empty in every request
 * except a follow-up.
 */
public record GenerationRequest(DocumentKind kind, String meetingTitle, Instant scheduledStart, List<ContextItem> items, String notes) {

    public GenerationRequest {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(meetingTitle, "meetingTitle");
        Objects.requireNonNull(scheduledStart, "scheduledStart");
        Objects.requireNonNull(items, "items");
        items = List.copyOf(items);
        notes = notes == null ? "" : notes;
    }

    public GenerationRequest(DocumentKind kind, String meetingTitle, Instant scheduledStart, List<ContextItem> items) {
        this(kind, meetingTitle, scheduledStart, items, "");
    }
}
