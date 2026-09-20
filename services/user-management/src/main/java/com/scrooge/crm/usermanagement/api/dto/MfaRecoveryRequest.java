package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A non-secret helpdesk reference proving the required staff verification occurred. */
public record MfaRecoveryRequest(@NotBlank @Size(max = 128) String verificationReference) {
}
