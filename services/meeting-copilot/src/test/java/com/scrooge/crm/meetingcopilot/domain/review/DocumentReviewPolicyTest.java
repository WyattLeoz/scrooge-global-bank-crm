package com.scrooge.crm.meetingcopilot.domain.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Every legal and illegal transition for every action, from every status -
 * the Phase 6 exit criterion. {@code APPROVED} is terminal; every action
 * from it is illegal, matching {@code NOT_GENERATED} and {@code GENERATING},
 * which have nothing yet to edit, approve or regenerate.
 */
class DocumentReviewPolicyTest {

    private final DocumentReviewPolicy policy = new DocumentReviewPolicy();

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = {"READY_FOR_REVIEW", "NEEDS_REVIEW"})
    void editIsLegalFromReviewableStatusesAndAlwaysResultsInReadyForReview(DocumentStatus status) {
        assertThat(policy.resultOfEdit(status)).isEqualTo(DocumentStatus.READY_FOR_REVIEW);
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = {"READY_FOR_REVIEW", "NEEDS_REVIEW"}, mode = EnumSource.Mode.EXCLUDE)
    void editIsIllegalFromEveryOtherStatus(DocumentStatus status) {
        assertThatThrownBy(() -> policy.resultOfEdit(status)).isInstanceOf(IllegalDocumentTransitionException.class);
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = {"READY_FOR_REVIEW", "NEEDS_REVIEW"})
    void approveIsLegalFromReviewableStatusesAndAlwaysResultsInApproved(DocumentStatus status) {
        assertThat(policy.resultOfApprove(status)).isEqualTo(DocumentStatus.APPROVED);
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = {"READY_FOR_REVIEW", "NEEDS_REVIEW"}, mode = EnumSource.Mode.EXCLUDE)
    void approveIsIllegalFromEveryOtherStatus(DocumentStatus status) {
        assertThatThrownBy(() -> policy.resultOfApprove(status)).isInstanceOf(IllegalDocumentTransitionException.class);
    }

    @ParameterizedTest
    @EnumSource(value = DocumentStatus.class, names = {"READY_FOR_REVIEW", "NEEDS_REVIEW", "GENERATION_FAILED"})
    void regenerateIsLegalFromReviewableOrFailedStatuses(DocumentStatus status) {
        assertThat(policy.resultOfRegenerate(status, EditState.NOT_EDITED)).isEqualTo(DocumentStatus.READY_FOR_REVIEW);
    }

    @ParameterizedTest
    @EnumSource(
            value = DocumentStatus.class,
            names = {"READY_FOR_REVIEW", "NEEDS_REVIEW", "GENERATION_FAILED"},
            mode = EnumSource.Mode.EXCLUDE)
    void regenerateIsIllegalFromEveryOtherStatus(DocumentStatus status) {
        assertThatThrownBy(() -> policy.resultOfRegenerate(status, EditState.NOT_EDITED))
                .isInstanceOf(IllegalDocumentTransitionException.class);
    }

    @Test
    void regenerateLandsAsNeedsReviewWhenTheSupersededVersionWasEdited() {
        assertThat(policy.resultOfRegenerate(DocumentStatus.READY_FOR_REVIEW, EditState.EDITED))
                .isEqualTo(DocumentStatus.NEEDS_REVIEW);
    }

    @Test
    void regenerateLandsAsReadyForReviewWhenTheSupersededVersionWasNotEdited() {
        assertThat(policy.resultOfRegenerate(DocumentStatus.READY_FOR_REVIEW, EditState.NOT_EDITED))
                .isEqualTo(DocumentStatus.READY_FOR_REVIEW);
    }
}
