package com.scrooge.crm.meetingcopilot.domain.context;

import java.time.Instant;
import java.util.Objects;

/**
 * One piece of context gathered from a source, before selection.
 *
 * <p>The single shape all three gathering ports ({@code ClientDirectoryPort},
 * {@code TransactionQueryPort} via
 * {@code com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary#toCandidate()},
 * and {@code ExternalContextPort}) produce, so {@link ContextSelectionPolicy}
 * has one input type to reason about instead of three near-identical records.
 */
public record ContextCandidate(SourceKind sourceKind, String sourceRef, Instant occurredAt, String content) {

    public ContextCandidate {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceRef, "sourceRef");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(content, "content");
    }
}
