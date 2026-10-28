package com.scrooge.crm.clientmanagement.api.dto;

import java.util.Map;

public record PublicOnboardingInfoResponse(
    String firstName,
    Map<String, String> requirements
) {
}
