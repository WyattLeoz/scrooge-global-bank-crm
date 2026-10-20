package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Frozen Account representation. The field set and ordering match the canonical Account contract
 * (CreateAccount fields plus {@code accountId}, {@code createdAt}, and {@code recordVersion}).
 */
@Schema(description = "Bank account details")
public record AccountResponse(
    @Schema(description = "Unique account identifier", example = "11111111-1111-4111-8111-111111111111")
    UUID accountId,

    @Schema(description = "Owning client identifier", example = "f47ac10b-58cc-4372-a567-0e02b2c3d479")
    UUID clientId,

    @Schema(description = "Account type", example = "Savings")
    String accountType,

    @Schema(description = "Account status", example = "Active")
    String accountStatus,

    @Schema(description = "Account opening date", example = "2026-09-12")
    LocalDate openingDate,

    @Schema(description = "Initial deposit as a NUMERIC(19,4) decimal", example = "1250.5000")
    BigDecimal initialDeposit,

    @Schema(description = "ISO 4217 currency code", example = "SGD")
    String currency,

    @Schema(description = "Originating branch identifier", example = "SG-CBD-01")
    String branchId,

    @Schema(description = "Record creation timestamp in UTC", example = "2026-09-19T03:00:00Z")
    Instant createdAt,

    @Schema(description = "Optimistic locking record version", example = "0")
    long recordVersion
) {

    public static AccountResponse from(Account account) {
        return new AccountResponse(
            account.accountId(),
            account.clientId(),
            account.accountType(),
            account.accountStatus(),
            account.openingDate(),
            account.initialDeposit(),
            account.currency(),
            account.branchId(),
            account.createdAt(),
            account.recordVersion()
        );
    }
}
