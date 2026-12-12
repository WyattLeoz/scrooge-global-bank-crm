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
 *
 * <p>{@link #title} and {@link #sourceUrl} are nullable and only ever set by
 * an adapter that has a genuine one to give (Google Calendar's own
 * {@code htmlLink}, Gmail's documented permalink format) - never fabricated.
 * Most sources (CRM, bank, stub connectors) have neither, and the 4-arg
 * constructor below covers them without every call site needing to know
 * about citation metadata.
 */
public record ContextCandidate(SourceKind sourceKind, String sourceRef, Instant occurredAt, String content, String title, String sourceUrl) {

    public ContextCandidate {
        Objects.requireNonNull(sourceKind, "sourceKind");
        Objects.requireNonNull(sourceRef, "sourceRef");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(content, "content");
    }

    public ContextCandidate(SourceKind sourceKind, String sourceRef, Instant occurredAt, String content) {
        this(sourceKind, sourceRef, occurredAt, content, null, null);
    }
}
