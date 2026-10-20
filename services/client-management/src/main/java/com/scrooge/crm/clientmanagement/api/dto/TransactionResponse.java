package com.scrooge.crm.clientmanagement.api.dto;

import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Public read-only transaction representation. The field set matches the frozen forward contract
 * ({@code TransactionResponse}); internal import metadata (checkpoints, rejections, raw source
 * payloads, importer runs) is excluded. Amount is a fixed-precision {@code NUMERIC(19,4)} decimal
 * serialized as a JSON number, consistent with the frozen contract and its canonical fixture.
 */
@Schema(description = "Public read-only transaction view. Internal import metadata is excluded.")
public record TransactionResponse(
    @Schema(description = "CRM-generated transaction identifier, stable for the life of the record", format = "uuid")
    UUID transactionId,

    @Schema(description = "Stable identifier for the external banking source", example = "CORE_BANKING_SIMULATOR")
    String sourceSystem,

    @Schema(description = "Identifier assigned by the source system", example = "SIM-2026-000123")
    String bankTransactionId,

    @Schema(description = "Owning client identifier", format = "uuid")
    UUID clientId,

    @Schema(description = "Affected account identifier; always belongs to clientId", format = "uuid")
    UUID accountId,

    @Schema(description = "Transaction direction")
    TransactionType type,

    @Schema(description = "Positive NUMERIC(19,4) amount", example = "1250.5000")
    BigDecimal amount,

    @Schema(description = "ISO 4217 currency code", example = "SGD")
    String currency,

    @Schema(description = "Source transaction instant", format = "date-time")
    Instant occurredAt,

    @Schema(description = "Source-owned transaction status")
    TransactionStatus status,

    @Schema(description = "Source change timestamp used to reject stale updates when supplied", nullable = true)
    Instant sourceUpdatedAt,

    @Schema(description = "CRM import instant", format = "date-time")
    Instant importedAt
) {

    public static TransactionResponse from(BankTransaction transaction) {
        return new TransactionResponse(
            transaction.transactionId(),
            transaction.sourceSystem(),
            transaction.bankTransactionId(),
            transaction.clientId(),
            transaction.accountId(),
            transaction.type(),
            transaction.amount(),
            transaction.currency(),
            transaction.occurredAt(),
            transaction.status(),
            transaction.sourceUpdatedAt(),
            transaction.importedAt()
        );
    }
}
