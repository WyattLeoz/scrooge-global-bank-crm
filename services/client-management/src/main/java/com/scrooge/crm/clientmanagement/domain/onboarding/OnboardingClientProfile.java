package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.util.UUID;

public record OnboardingClientProfile(
    UUID clientId,
    String firstName,
    String lastName,
    String email
) {
}
