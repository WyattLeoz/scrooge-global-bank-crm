package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.account.IsoCurrency;
import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionMoney;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The field rules every imported transaction record passes, whichever importer read it: the JSON
 * change stream and the bank CSV file reject a record for the same reasons. Field values arrive as
 * text, exactly as the source wrote them; a {@code null} or blank value is missing.
 *
 * <p>
 * A record that passes becomes a {@link SourceTransaction}. One that does not becomes a
 * {@link SourceRecordRejection} naming the first field that failed, with a fixed detail. Field values
 * are never copied into a rejection, a message, or a log.
 */
public final class SourceRecordValidator {

    public static final String BANK_TRANSACTION_ID = "bank_transaction_id";
    public static final String CLIENT_ID = "client_id";
    public static final String ACCOUNT_ID = "account_id";
    public static final String LEGAL_ENTITY_ID = "legal_entity_id";
    public static final String TYPE = "type";
    public static final String AMOUNT = "amount";
    public static final String CURRENCY = "currency";
    public static final String OCCURRED_AT = "occurred_at";
    public static final String STATUS = "status";
    public static final String SOURCE_UPDATED_AT = "source_updated_at";

    /** The record's fields in the order a bank file's header lists them. */
    public static final List<String> FIELDS = List.of(BANK_TRANSACTION_ID, CLIENT_ID, ACCOUNT_ID,
        LEGAL_ENTITY_ID, TYPE, AMOUNT, CURRENCY, OCCURRED_AT, STATUS, SOURCE_UPDATED_AT);

    /** The longest bank transaction ID the CRM stores; it is also the rejection's record key. */
    public static final int MAX_BANK_TRANSACTION_ID_LENGTH = 200;

    // A positive amount written plainly: digits, an optional '.' and fraction, no sign or exponent.
    private static final Pattern PLAIN_DECIMAL = Pattern.compile("[0-9]+(\\.[0-9]+)?");

    private final String sourceSystem;
    private final String legalEntityId;

    public SourceRecordValidator(String sourceSystem, String legalEntityId) {
        if (sourceSystem == null || sourceSystem.isBlank()) {
            throw new IllegalArgumentException("source system is required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legal entity ID is required");
        }
        this.sourceSystem = sourceSystem;
        this.legalEntityId = legalEntityId;
    }

    /** One record's field values as the source wrote them. */
    public record Fields(
        String bankTransactionId,
        String clientId,
        String accountId,
        String legalEntityId,
        String type,
        String amount,
        String currency,
        String occurredAt,
        String status,
        String sourceUpdatedAt
    ) {
    }

    /** A record that passed every field rule, or why it did not. */
    public sealed interface Result permits Valid, Invalid {
    }

    public record Valid(SourceTransaction transaction) implements Result {
    }

    public record Invalid(SourceRecordRejection rejection) implements Result {
    }

    public Result validate(Fields fields) {
        String key = recordKey(fields.bankTransactionId());
        String bankTransactionId = present(fields.bankTransactionId());
        if (bankTransactionId == null) {
            return reject(key, TransactionRejectionReason.MISSING_REQUIRED_FIELD, BANK_TRANSACTION_ID);
        }
        if (bankTransactionId.length() > MAX_BANK_TRANSACTION_ID_LENGTH) {
            return reject(key, TransactionRejectionReason.INVALID_FIELD_FORMAT, BANK_TRANSACTION_ID);
        }
        Invalid invalid = uuidProblem(key, fields.clientId(), CLIENT_ID);
        if (invalid != null) {
            return invalid;
        }
        invalid = uuidProblem(key, fields.accountId(), ACCOUNT_ID);
        if (invalid != null) {
            return invalid;
        }
        String recordEntity = present(fields.legalEntityId());
        if (recordEntity == null) {
            return reject(key, TransactionRejectionReason.MISSING_REQUIRED_FIELD, LEGAL_ENTITY_ID);
        }
        if (!legalEntityId.equals(recordEntity)) {
            return reject(key, TransactionRejectionReason.LEGAL_ENTITY_MISMATCH, LEGAL_ENTITY_ID);
        }
        TransactionType type = enumValue(fields.type(), TransactionType.class);
        if (type == null) {
            return reject(key, TransactionRejectionReason.INVALID_ENUM_VALUE, TYPE);
        }
        BigDecimal amount = money(fields.amount());
        if (amount == null) {
            return reject(key, TransactionRejectionReason.INVALID_MONEY, AMOUNT);
        }
        if (!validCurrency(fields.currency())) {
            return reject(key, TransactionRejectionReason.INVALID_CURRENCY, CURRENCY);
        }
        invalid = instantProblem(key, fields.occurredAt(), OCCURRED_AT);
        if (invalid != null) {
            return invalid;
        }
        invalid = instantProblem(key, fields.sourceUpdatedAt(), SOURCE_UPDATED_AT);
        if (invalid != null) {
            return invalid;
        }
        Instant occurredAt = Instant.parse(present(fields.occurredAt()));
        Instant sourceUpdatedAt = Instant.parse(present(fields.sourceUpdatedAt()));
        if (sourceUpdatedAt.isBefore(occurredAt)) {
            // The database refuses a change recorded before the transaction itself; rejecting it here
            // keeps one bad record from failing every other record saved with it.
            return new Invalid(new SourceRecordRejection(key, TransactionRejectionReason.INVALID_FIELD_FORMAT,
                "record was updated before it occurred", SOURCE_UPDATED_AT));
        }
        TransactionStatus status = enumValue(fields.status(), TransactionStatus.class);
        if (status == null) {
            return reject(key, TransactionRejectionReason.INVALID_ENUM_VALUE, STATUS);
        }
        return new Valid(new SourceTransaction(sourceSystem, bankTransactionId,
            UUID.fromString(present(fields.clientId())), UUID.fromString(present(fields.accountId())),
            recordEntity, type, amount, present(fields.currency()), occurredAt, status, sourceUpdatedAt));
    }

    /**
     * A fixed, neutral detail for a rejection category. It never echoes a field value, amount, or
     * any part of the source record.
     */
    public static String sanitizedDetail(TransactionRejectionReason reason) {
        return switch (reason) {
            case LEGAL_ENTITY_MISMATCH -> "record belongs to a different legal entity";
            case INVALID_ENUM_VALUE -> "record carries an unsupported coded value";
            case INVALID_MONEY -> "record value is not a positive fixed-precision number";
            case INVALID_CURRENCY -> "record currency code is not ISO 4217";
            case INVALID_FIELD_FORMAT -> "record field value cannot be read";
            case MALFORMED_LINE -> "line is not a CSV v1 record";
            default -> "record is missing a required field";
        };
    }

    /** The record's key for its rejection, when it is present and short enough to keep. */
    public static String recordKey(String bankTransactionId) {
        String key = present(bankTransactionId);
        return key == null || key.length() > MAX_BANK_TRANSACTION_ID_LENGTH ? null : key;
    }

    private static Invalid reject(String key, TransactionRejectionReason reason, String field) {
        return new Invalid(new SourceRecordRejection(key, reason, sanitizedDetail(reason), field));
    }

    private static Invalid uuidProblem(String key, String value, String field) {
        String text = present(value);
        if (text == null) {
            return reject(key, TransactionRejectionReason.MISSING_REQUIRED_FIELD, field);
        }
        try {
            UUID.fromString(text);
            return null;
        } catch (IllegalArgumentException unreadable) {
            return reject(key, TransactionRejectionReason.INVALID_FIELD_FORMAT, field);
        }
    }

    private static Invalid instantProblem(String key, String value, String field) {
        String text = present(value);
        if (text == null) {
            return reject(key, TransactionRejectionReason.MISSING_REQUIRED_FIELD, field);
        }
        try {
            Instant.parse(text);
            return null;
        } catch (DateTimeParseException unreadable) {
            return reject(key, TransactionRejectionReason.INVALID_FIELD_FORMAT, field);
        }
    }

    private static <E extends Enum<E>> E enumValue(String value, Class<E> type) {
        String text = present(value);
        if (text == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, text);
        } catch (IllegalArgumentException unknown) {
            return null;
        }
    }

    private static BigDecimal money(String value) {
        String text = present(value);
        if (text == null || !PLAIN_DECIMAL.matcher(text).matches()) {
            return null;
        }
        BigDecimal amount = new BigDecimal(text);
        try {
            TransactionMoney.of(amount);
            return amount;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    private static boolean validCurrency(String value) {
        if (value == null) {
            return false;
        }
        try {
            IsoCurrency.of(value);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static String present(String value) {
        return value == null || value.isBlank() ? null : value;
    }
}
