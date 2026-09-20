package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The sole secret accepted by the authenticated password-change endpoint. */
public record PasswordChangeRequest(@NotBlank @Size(max = 256) String newPassword) {
}
