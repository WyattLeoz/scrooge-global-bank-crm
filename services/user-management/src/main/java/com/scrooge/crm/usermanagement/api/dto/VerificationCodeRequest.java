package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.Pattern;

public record VerificationCodeRequest(@Pattern(regexp = "\\d{8}") String code) {
}
