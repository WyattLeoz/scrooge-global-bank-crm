package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.client.VerificationReviewCommand;
import com.scrooge.crm.clientmanagement.domain.client.VerificationReviewCommand.ReviewMethod;
import com.scrooge.crm.clientmanagement.domain.client.VerificationReviewCommand.Result;
import com.scrooge.crm.clientmanagement.domain.client.VerificationReviewCommand.ReasonCode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** No images, document identifiers, reviewer identity or caller-supplied timestamps. */
public record SubmitVerificationReviewRequest(
    @NotNull @PositiveOrZero Long profileVersion,
    @NotNull ReviewMethod reviewMethod,
    @NotBlank String evidenceReference,
    @NotNull Result result,
    @NotNull ReasonCode reasonCode,
    @NotNull Boolean identityEvidenceReviewed,
    @NotNull Boolean nameMatches,
    @NotNull Boolean dateOfBirthMatches,
    @NotNull Boolean attested
) {
    public VerificationReviewCommand toCommand() {
        return new VerificationReviewCommand(profileVersion, reviewMethod, evidenceReference, result, reasonCode,
            identityEvidenceReviewed, nameMatches, dateOfBirthMatches, attested);
    }
}
