package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.account.AccountStatus;
import com.scrooge.crm.clientmanagement.domain.account.AccountType;
import com.scrooge.crm.clientmanagement.domain.account.CreateAccountCommand;
import io.swagger.v3.oas.annotations.media.Schema;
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
 * Account creation request body. Validation constraints follow the frozen canonical Account
 * {@code CreateAccountRequest}, so status codes and problem responses are unchanged, except that the
 * account type and status are now fixed lists instead of free text.
 */
public record CreateAccountRequest(
    @NotNull UUID clientId,
    @Schema(description = "Account type", allowableValues = {"Savings", "Checking", "Business"})
    @NotBlank @Pattern(regexp = AccountType.LABEL_PATTERN) String accountType,
    @Schema(description = "Account status", allowableValues = {"Active", "Inactive", "Pending"})
    @NotBlank @Pattern(regexp = AccountStatus.LABEL_PATTERN) String accountStatus,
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
