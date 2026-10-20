package com.scrooge.crm.clientmanagement.domain.client;

/** An authorized Agent's explicit findings, never a comparison of self-copied profile fields. */
public record VerificationReviewCommand(
    long profileVersion,
    ReviewMethod reviewMethod,
    String evidenceReference,
    Result result,
    ReasonCode reasonCode,
    boolean identityEvidenceReviewed,
    boolean nameMatches,
    boolean dateOfBirthMatches,
    boolean attested
) {
    public enum ReviewMethod { IN_PERSON, EXISTING_REVIEW_RECORD }
    public enum Result { PASSED, FAILED }
    public enum ReasonCode { MANUAL_REVIEW_PASSED, IDENTITY_MISMATCH, INSUFFICIENT_EVIDENCE, REVIEW_INCOMPLETE }

    public VerificationReviewCommand {
        if (profileVersion < 0) throw new ClientValidationException("profileVersion", "Must be non-negative");
        if (reviewMethod == null) throw new ClientValidationException("reviewMethod", "Select a review method");
        evidenceReference = evidenceReference == null ? "" : evidenceReference.trim();
        if (!evidenceReference.matches("[A-Za-z0-9_.:-]{1,120}")) {
            throw new ClientValidationException("evidenceReference", "Use a non-sensitive check reference of 1–120 letters, digits, hyphens, underscores, periods or colons");
        }
        if (result == null) throw new ClientValidationException("result", "Select a review result");
        if (!attested) throw new ClientValidationException("attested", "Confirm that these findings reflect the review you performed");
        boolean allMatched = identityEvidenceReviewed && nameMatches && dateOfBirthMatches;
        if (result == Result.PASSED && (!allMatched || reasonCode != ReasonCode.MANUAL_REVIEW_PASSED)) {
            throw new ClientValidationException("result", "A passing review requires all findings and the passing reason");
        }
        if (result == Result.FAILED && (allMatched || reasonCode == null || reasonCode == ReasonCode.MANUAL_REVIEW_PASSED)) {
            throw new ClientValidationException("reasonCode", "A failed review requires a failed finding and a failure reason");
        }
    }
}
