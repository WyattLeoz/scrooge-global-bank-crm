package com.scrooge.crm.meetingcopilot.domain.generation;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Everything {@link DocumentGenerationPort} needs to draft one document:
 * which kind, the meeting it is for, and the bounded context selected for
 * it. Carries persisted {@link ContextItem} rows (not
 * {@code SelectedContextItem}) because the caller already has real item IDs
 * to trace {@code SourceReference} rows back to.
 */
public record GenerationRequest(DocumentKind kind, String meetingTitle, Instant scheduledStart, List<ContextItem> items) {

    public GenerationRequest {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(meetingTitle, "meetingTitle");
        Objects.requireNonNull(scheduledStart, "scheduledStart");
        Objects.requireNonNull(items, "items");
        items = List.copyOf(items);
    }
}
