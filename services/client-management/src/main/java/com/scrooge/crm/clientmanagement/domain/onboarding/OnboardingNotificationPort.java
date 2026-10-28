package com.scrooge.crm.clientmanagement.domain.onboarding;

public interface OnboardingNotificationPort {

    void sendDirectMagicLinkEmail(String recipientEmail, String firstName, String lastName, String rawToken);
}
