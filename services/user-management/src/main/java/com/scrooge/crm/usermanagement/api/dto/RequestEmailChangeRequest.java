package com.scrooge.crm.usermanagement.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RequestEmailChangeRequest(@NotBlank @Email @Size(max = 255) String email) {
}
