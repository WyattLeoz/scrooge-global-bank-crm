package com.scrooge.crm.accountmanagement.api.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

public record CreateAccountRequest(@NotNull UUID clientId,
        @NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z][A-Za-z -]*") String accountType,
        @NotBlank @Size(max = 30) @Pattern(regexp = "[A-Za-z][A-Za-z -]*") String accountStatus,
        @NotNull LocalDate openingDate,
        @NotNull @PositiveOrZero @Digits(integer = 15, fraction = 4) BigDecimal initialDeposit,
        @NotBlank @Pattern(regexp = "SGD") String currency,
        @NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z0-9_-]+") String branchId) {
}
