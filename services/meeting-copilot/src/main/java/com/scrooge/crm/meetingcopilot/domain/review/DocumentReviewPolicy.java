package com.scrooge.crm.meetingcopilot.domain.review;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;

/**
 * Owns every legal status transition for a {@code GeneratedDocument} - pure,
 * no Spring, no I/O, no clock access, per AGENTS.md's rule for a
 * {@code *Policy} class. Every input arrives as a parameter, including
 * whether the version being superseded carries an agent edit
 * ({@link EditState}), which the caller reads from the entity.
 *
 * <p>{@code APPROVED} is terminal: no action is legal from it. Regeneration
 * is additionally legal from {@code GENERATION_FAILED} - a failed generation
 * still deserves a retry - unlike edit or approve, which need something to
 * edit or approve in the first place.
 */
public final class DocumentReviewPolicy {

    private static final DocumentStatus[] EDITABLE = {DocumentStatus.READY_FOR_REVIEW, DocumentStatus.NEEDS_REVIEW};
    private static final DocumentStatus[] APPROVABLE = {DocumentStatus.READY_FOR_REVIEW, DocumentStatus.NEEDS_REVIEW};
    private static final DocumentStatus[] REGENERABLE =
            {DocumentStatus.READY_FOR_REVIEW, DocumentStatus.NEEDS_REVIEW, DocumentStatus.GENERATION_FAILED};

    /** @throws IllegalDocumentTransitionException if {@code current} does not permit an edit */
    public DocumentStatus resultOfEdit(DocumentStatus current) {
        requireOneOf(current, "edit", EDITABLE);
        return DocumentStatus.READY_FOR_REVIEW;
    }

    /** @throws IllegalDocumentTransitionException if {@code current} does not permit approval */
    public DocumentStatus resultOfApprove(DocumentStatus current) {
        requireOneOf(current, "approve", APPROVABLE);
        return DocumentStatus.APPROVED;
    }

    /**
     * @param supersededEditState whether the version being replaced carries an agent edit -
     *                            if so, the new version lands as {@code NEEDS_REVIEW} rather
     *                            than silently replacing what the agent already reviewed
     * @throws IllegalDocumentTransitionException if {@code current} does not permit regeneration
     */
    public DocumentStatus resultOfRegenerate(DocumentStatus current, EditState supersededEditState) {
        requireOneOf(current, "regenerate", REGENERABLE);
        return supersededEditState == EditState.EDITED ? DocumentStatus.NEEDS_REVIEW : DocumentStatus.READY_FOR_REVIEW;
    }

    private static void requireOneOf(DocumentStatus current, String action, DocumentStatus[] legal) {
        for (DocumentStatus status : legal) {
            if (status == current) {
                return;
            }
        }
        throw new IllegalDocumentTransitionException(current, action);
    }
}
