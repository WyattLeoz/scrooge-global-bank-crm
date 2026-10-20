package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.account.CreateAccountCommand;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Account creation request body. Validation constraints reproduce the frozen canonical Account
 * {@code CreateAccountRequest} exactly so status codes and problem responses are unchanged.
 */
public record CreateAccountRequest(
    @NotNull UUID clientId,
    @NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z][A-Za-z -]*") String accountType,
    @NotBlank @Size(max = 30) @Pattern(regexp = "[A-Za-z][A-Za-z -]*") String accountStatus,
    @NotNull LocalDate openingDate,
    @NotNull @PositiveOrZero @Digits(integer = 15, fraction = 4) BigDecimal initialDeposit,
    @NotBlank @Pattern(regexp = "SGD") String currency,
    @NotBlank @Size(max = 40) @Pattern(regexp = "[A-Za-z0-9_-]+") String branchId
) {

    public CreateAccountCommand toCommand() {
        return new CreateAccountCommand(
            clientId,
            accountType,
            accountStatus,
            openingDate,
            initialDeposit,
            currency,
            branchId
        );
    }
}
