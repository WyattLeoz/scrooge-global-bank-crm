package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.util.List;

public interface OnboardingQueuePort {

    void requestRead(String bucket, String key);

    List<OnboardingQueueMessage> pollReadings();

    void acknowledge(String receiptHandle);
}
