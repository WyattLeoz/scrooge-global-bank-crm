package com.scrooge.crm.clientmanagement.domain.onboarding;

/**
 * One reading from the onboarding readings queue. {@code identityNumber} is the full NRIC/FIN the
 * reader found on an identity document: it is hashed as soon as the reading is applied and never
 * stored, logged or printed, so {@link #toString()} leaves it out.
 */
public record OnboardingQueueMessage(
    String receiptHandle,
    String s3Key,
    String status,
    String extractionJson,
    String identityNumber,
    String identityNumberStatus
) {

    @Override
    public String toString() {
        return "OnboardingQueueMessage[s3Key=" + s3Key + ", status=" + status
            + ", identityNumberStatus=" + identityNumberStatus + "]";
    }
}
