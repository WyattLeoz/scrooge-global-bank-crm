package com.scrooge.crm.meetingcopilot.domain.generation;

/**
 * Review state of a {@link GeneratedDocument}.
 *
 * <p>{@code READY_TO_SHARE} in the written spec maps to {@link #APPROVED}
 * here: a document is shareable only once an Agent has approved it.
 */
public enum DocumentStatus {
    NOT_GENERATED,
    GENERATING,
    READY_FOR_REVIEW,
    NEEDS_REVIEW,
    APPROVED,
    GENERATION_FAILED
}
