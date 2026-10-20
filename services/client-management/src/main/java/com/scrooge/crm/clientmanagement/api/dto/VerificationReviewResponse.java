package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.VerificationReview;
import com.scrooge.crm.clientmanagement.domain.client.VerificationReviewCommand.ReviewMethod;
import com.scrooge.crm.clientmanagement.domain.client.VerificationReviewCommand.Result;
import com.scrooge.crm.clientmanagement.domain.client.VerificationReviewCommand.ReasonCode;
import java.time.Instant;
import java.util.UUID;

/** Immutable receipt; approvedAtSubmission does not describe the client's current state. */
public record VerificationReviewResponse(
    UUID reviewId,
    UUID clientId,
    String legalEntityId,
    long profileVersion,
    ReviewMethod reviewMethod,
    String evidenceReference,
    Result result,
    ReasonCode reasonCode,
    boolean identityEvidenceReviewed,
    boolean nameMatches,
    boolean dateOfBirthMatches,
    boolean attested,
    String reviewedBy,
    Instant reviewedAt,
    boolean approvedAtSubmission
) {
    public static VerificationReviewResponse from(VerificationReview review) {
        return new VerificationReviewResponse(review.reviewId(), review.clientId(), review.legalEntityId(),
            review.profileVersion(), review.reviewMethod(), review.evidenceReference(), review.result(), review.reasonCode(),
            review.identityEvidenceReviewed(), review.nameMatches(), review.dateOfBirthMatches(), review.attested(),
            review.reviewedBy(), review.reviewedAt(), review.approvedAtSubmission());
    }
}
