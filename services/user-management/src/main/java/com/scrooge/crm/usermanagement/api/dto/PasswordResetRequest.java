package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Public reset requests contain only an email; the response never reveals its existence. */
public record PasswordResetRequest(@NotBlank @Email @Size(max = 255) String email) {
}
