package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Secrets are consumed immediately by Cognito and never persisted. */
public record PasswordResetCompletionRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(max = 256) String code,
        @NotBlank @Size(max = 256) String newPassword) {
}
