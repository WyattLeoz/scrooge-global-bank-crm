package com.scrooge.crm.clientmanagement.domain.importing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.transaction.SourceTransaction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;

/** The record rules shared by the bank file parser and the JSON change stream. */
class SourceRecordValidatorTest {

    private static final String CLIENT = "11111111-1111-4111-8111-111111111111";
    private static final String ACCOUNT = "22222222-2222-4222-8222-222222222222";
    private static final String ENTITY = "SG-TEST-ENTITY";

    private final SourceRecordValidator validator = new SourceRecordValidator("CORE-BANK", ENTITY);

    @Test
    void aCompleteRecordBecomesASourceTransaction() {
        SourceTransaction transaction = valid(fields(f -> f));

        assertThat(transaction.sourceSystem()).isEqualTo("CORE-BANK");
        assertThat(transaction.bankTransactionId()).isEqualTo("BTX-1");
        assertThat(transaction.clientId()).isEqualTo(UUID.fromString(CLIENT));
        assertThat(transaction.accountId()).isEqualTo(UUID.fromString(ACCOUNT));
        assertThat(transaction.legalEntityId()).isEqualTo(ENTITY);
        assertThat(transaction.type()).isEqualTo(TransactionType.DEPOSIT);
        assertThat(transaction.amount()).isEqualByComparingTo(new BigDecimal("125.50"));
        assertThat(transaction.currency()).isEqualTo("SGD");
        assertThat(transaction.occurredAt()).isEqualTo(Instant.parse("2026-10-01T02:00:00Z"));
        assertThat(transaction.status()).isEqualTo(TransactionStatus.COMPLETED);
        assertThat(transaction.sourceUpdatedAt()).isEqualTo(Instant.parse("2026-10-01T02:05:00Z"));
    }

    @Test
    void valuesAreNotTrimmedSoAPaddedCodeIsRefused() {
        assertThat(invalid(fields(f -> f.with(4, " WITHDRAWAL "))).reason())
            .isEqualTo(TransactionRejectionReason.INVALID_ENUM_VALUE);
        assertThat(invalid(fields(f -> f.with(5, " 125.50"))).reason())
            .isEqualTo(TransactionRejectionReason.INVALID_MONEY);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {
        "0, '', MISSING_REQUIRED_FIELD, bank_transaction_id",
        "1, '', MISSING_REQUIRED_FIELD, client_id",
        "1, not-a-uuid, INVALID_FIELD_FORMAT, client_id",
        "2, NULL, MISSING_REQUIRED_FIELD, account_id",
        "2, 1234, INVALID_FIELD_FORMAT, account_id",
        "3, '', MISSING_REQUIRED_FIELD, legal_entity_id",
        "3, HK-TEST-ENTITY, LEGAL_ENTITY_MISMATCH, legal_entity_id",
        "4, TRANSFER, INVALID_ENUM_VALUE, type",
        "4, deposit, INVALID_ENUM_VALUE, type",
        "5, -5, INVALID_MONEY, amount",
        "5, 0, INVALID_MONEY, amount",
        "5, 1e3, INVALID_MONEY, amount",
        "5, '1,000', INVALID_MONEY, amount",
        "5, 1.23456, INVALID_MONEY, amount",
        "5, '', INVALID_MONEY, amount",
        "6, sgd, INVALID_CURRENCY, currency",
        "6, XXXX, INVALID_CURRENCY, currency",
        "7, '', MISSING_REQUIRED_FIELD, occurred_at",
        "7, not-a-date, INVALID_FIELD_FORMAT, occurred_at",
        "7, 2026-10-01, INVALID_FIELD_FORMAT, occurred_at",
        "8, REVERSED, INVALID_ENUM_VALUE, status",
        "9, '', MISSING_REQUIRED_FIELD, source_updated_at",
        "9, 2026-10-01T01:00:00Z, INVALID_FIELD_FORMAT, source_updated_at"
    })
    void eachRuleNamesItsReasonAndField(int index, String value, TransactionRejectionReason reason, String field) {
        SourceRecordRejection rejection = invalid(fields(f -> f.with(index, value)));

        assertThat(rejection.reason()).isEqualTo(reason);
        assertThat(rejection.fieldName()).isEqualTo(field);
        assertThat(rejection.sanitizedDetail()).isNotBlank().doesNotContain(value == null || value.isEmpty() ? "\0" : value);
    }

    @Test
    void theRejectionKeepsTheRecordKeyButNoOtherValue() {
        SourceRecordRejection rejection = invalid(fields(f -> f.with(5, "-5")));

        assertThat(rejection.sourceRecordKey()).isEqualTo("BTX-1");
        assertThat(rejection.sanitizedDetail()).isEqualTo("record value is not a positive fixed-precision number");
    }

    @Test
    void anOverlongIdIsAFormatProblemAndIsNotKeptAsTheKey() {
        SourceRecordRejection rejection = invalid(fields(f -> f.with(0, "B".repeat(201))));

        assertThat(rejection.reason()).isEqualTo(TransactionRejectionReason.INVALID_FIELD_FORMAT);
        assertThat(rejection.fieldName()).isEqualTo("bank_transaction_id");
        assertThat(rejection.sourceRecordKey()).isNull();
        assertThat(SourceRecordValidator.recordKey("B".repeat(200))).hasSize(200);
    }

    @Test
    void theFirstFailingFieldInHeaderOrderIsReported() {
        SourceRecordRejection rejection = invalid(fields(f -> f.with(4, "TRANSFER").with(8, "REVERSED")));

        assertThat(rejection.fieldName()).isEqualTo("type");
    }

    @ParameterizedTest
    @EnumSource(TransactionRejectionReason.class)
    void everyReasonHasAFixedDetail(TransactionRejectionReason reason) {
        assertThat(SourceRecordValidator.sanitizedDetail(reason)).isNotBlank();
    }

    @Test
    void theSourceAndEntityAreRequired() {
        assertThatThrownBy(() -> new SourceRecordValidator(" ", ENTITY)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SourceRecordValidator("CORE-BANK", null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theFieldsAreTheCsvHeaderInOrder() {
        assertThat(SourceRecordValidator.FIELDS).containsExactly("bank_transaction_id", "client_id", "account_id",
            "legal_entity_id", "type", "amount", "currency", "occurred_at", "status", "source_updated_at");
    }

    private SourceTransaction valid(SourceRecordValidator.Fields fields) {
        SourceRecordValidator.Result result = validator.validate(fields);
        assertThat(result).isInstanceOf(SourceRecordValidator.Valid.class);
        return ((SourceRecordValidator.Valid) result).transaction();
    }

    private SourceRecordRejection invalid(SourceRecordValidator.Fields fields) {
        SourceRecordValidator.Result result = validator.validate(fields);
        assertThat(result).isInstanceOf(SourceRecordValidator.Invalid.class);
        return ((SourceRecordValidator.Invalid) result).rejection();
    }

    private static SourceRecordValidator.Fields fields(UnaryOperator<Row> change) {
        return change.apply(new Row(new String[] {
            "BTX-1", CLIENT, ACCOUNT, ENTITY, "DEPOSIT", "125.50", "SGD", "2026-10-01T02:00:00Z", "COMPLETED",
            "2026-10-01T02:05:00Z"
        })).fields();
    }

    private record Row(String[] values) {
        Row with(int index, String value) {
            String[] copy = values.clone();
            copy[index] = value;
            return new Row(copy);
        }

        SourceRecordValidator.Fields fields() {
            return new SourceRecordValidator.Fields(values[0], values[1], values[2], values[3], values[4], values[5],
                values[6], values[7], values[8], values[9]);
        }
    }
}
