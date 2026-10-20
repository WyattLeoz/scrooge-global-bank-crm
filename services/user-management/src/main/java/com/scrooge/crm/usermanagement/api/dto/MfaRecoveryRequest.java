package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;

/** The administrator's explicit authorization; recovery references are server-generated. */
public record MfaRecoveryRequest(
        @NotNull @AssertTrue(message = "Identity verification must be confirmed") Boolean identityVerified) {
}
