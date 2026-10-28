package com.scrooge.crm.clientmanagement.domain.onboarding;

public record OnboardingQueueMessage(
    String receiptHandle,
    String s3Key,
    String status,
    String extractionJson
) {
}
