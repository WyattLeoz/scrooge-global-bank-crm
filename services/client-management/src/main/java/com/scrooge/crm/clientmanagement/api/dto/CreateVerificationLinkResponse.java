package com.scrooge.crm.clientmanagement.api.dto;

public record CreateVerificationLinkResponse(
    String token,
    String verificationUrl
) {

    public CreateVerificationLinkResponse(String token) {
        this(token, "/api/v1/public/onboarding/" + token);
    }
}
