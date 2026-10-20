package com.scrooge.crm.usermanagement.api.dto;

/** A token-bound recovery hint, never permission to access the protected application. */
public record MfaRecoveryStatusResponse(boolean required) {
}
