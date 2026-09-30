package com.scrooge.crm.meetingcopilot.domain.context;

import java.time.Instant;
import java.util.Objects;

/**
 * One {@link ContextCandidate} that survived {@link ContextSelectionPolicy}:
 * within the relevance window, not a duplicate, and inside budget.
 * {@link #contentHash} and {@link #ordinal} are what get persisted onto
 * {@link ContextItem}, along with the candidate's {@link #title} and
 * {@link #sourceUrl} (both nullable, carried through unchanged).
 */
public record SelectedContextItem(
        SourceKind sourceKind, String sourceRef, Instant occurredAt,
        String content, String title, String sourceUrl, String contentHash, int ordinal) {

    public SelectedContextItem {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceRef, "sourceRef");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(contentHash, "contentHash");
        if (ordinal < 0) {
            throw new IllegalArgumentException("ordinal must not be negative");
        }
    }
}
