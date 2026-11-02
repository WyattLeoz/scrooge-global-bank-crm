package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.importing.SourceLine;
import com.scrooge.crm.clientmanagement.domain.importing.SourceRecordValidator;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** CSV v1: whole-file checks first, then each data line by itself, keeping line numbers. */
class BankFileParserTest {

    private static final Path FIXTURES = Path.of("demo/transaction-scenarios");
    private static final String HEADER = BankFileParser.HEADER;
    private static final String RECORD = "BTX-%d,11111111-1111-4111-8111-111111111111,"
        + "22222222-2222-4222-8222-222222222222,SG-TEST-ENTITY,DEPOSIT,125.50,SGD,2026-10-01T02:00:00Z,COMPLETED,"
        + "2026-10-01T02:05:00Z";

    private final BankFileParser parser = new BankFileParser(new SourceRecordValidator("CORE-BANK", "SG-TEST-ENTITY"),
        100_000, 4096);

    @Test
    void theSuccessfulFixtureHasTwelveRecordsTwoPerTypeAndStatus() throws IOException {
        ParsedBankFile parsed = parseFixture("01-successful.csv");

        assertThat(parsed.format()).isEqualTo(BankFileFormat.CSV_V1);
        assertThat(parsed.expectedRecordCount()).isEqualTo(12);
        assertThat(parsed.lines()).hasSize(12).allSatisfy(line -> assertThat(line).isInstanceOf(SourceLine.Transaction.class));
        assertThat(parsed.lines()).extracting(SourceLine::lineNumber).containsExactly(2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13);
        List<SourceLine.Transaction> transactions = parsed.lines().stream().map(SourceLine.Transaction.class::cast).toList();
        for (TransactionType type : TransactionType.values()) {
            for (TransactionStatus status : TransactionStatus.values()) {
                assertThat(transactions).filteredOn(line -> line.transaction().type() == type
                    && line.transaction().status() == status).hasSize(2);
            }
        }
    }

    @Test
    void thePartialFixtureRejectsSevenLinesByLineAndField() throws IOException {
        ParsedBankFile parsed = parseFixture("02-partially-successful.csv");

        assertThat(parsed.expectedRecordCount()).isEqualTo(9);
        assertThat(parsed.lines()).filteredOn(SourceLine.Transaction.class::isInstance)
            .extracting(SourceLine::lineNumber).containsExactly(2, 3);
        List<SourceLine.Rejected> rejected = parsed.lines().stream()
            .filter(SourceLine.Rejected.class::isInstance).map(SourceLine.Rejected.class::cast).toList();
        assertThat(rejected).extracting(SourceLine::lineNumber).containsExactly(4, 5, 6, 7, 8, 9, 10);
        assertThat(rejected).extracting(line -> line.rejection().reason()).containsExactly(
            TransactionRejectionReason.INVALID_ENUM_VALUE, TransactionRejectionReason.INVALID_ENUM_VALUE,
            TransactionRejectionReason.INVALID_MONEY, TransactionRejectionReason.MISSING_REQUIRED_FIELD,
            TransactionRejectionReason.INVALID_FIELD_FORMAT, TransactionRejectionReason.INVALID_FIELD_FORMAT,
            TransactionRejectionReason.MALFORMED_LINE);
        assertThat(rejected).extracting(line -> line.rejection().fieldName()).containsExactly(
            "type", "status", "amount", "bank_transaction_id", "client_id", "occurred_at", null);
        // The short line's first field is kept as its key; nothing else from it is.
        assertThat(rejected.getLast().rejection().sourceRecordKey()).isEqualTo("DUMMY-REJECT-SHORT-LINE");
        assertThat(rejected.getLast().rejection().sanitizedDetail()).isEqualTo("line is not a CSV v1 record");
    }

    @Test
    void theAllRejectedAndEmptyFixturesParse() throws IOException {
        assertThat(parseFixture("03-all-records-rejected.csv").lines()).hasSize(6)
            .allSatisfy(line -> assertThat(line).isInstanceOf(SourceLine.Rejected.class));
        ParsedBankFile empty = parseFixture("07-empty.csv");
        assertThat(empty.lines()).isEmpty();
        assertThat(empty.expectedRecordCount()).isZero();
        assertThat(parseFixture("08a-status-change-pending.csv").lines()).hasSize(2);
        assertThat(parseFixture("08b-status-change.csv").lines()).hasSize(2);
        assertThat(parseFixture("11-duplicate.csv")).isEqualTo(parseFixture("01-successful.csv"));
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", value = {
        "04-truncated.csv, RECORD_COUNT_MISMATCH, 9, CSV_V1",
        "04b-no-trailer.csv, MISSING_TRAILER, 4, CSV_V1",
        "05-corrupted-encoding.csv, INVALID_ENCODING, 5, TEXT",
        "06-unsupported-format.xml, UNSUPPORTED_FORMAT, NULL, XML",
        "06b-unsupported-format.xlsx, UNSUPPORTED_FORMAT, NULL, XLSX",
        "06c-xlsx-named.csv, UNSUPPORTED_FORMAT, NULL, XLSX",
        "07b-zero-bytes.csv, EMPTY_FILE, NULL, EMPTY",
        "10-wrong-header.csv, INVALID_HEADER, 1, TEXT"
    })
    void theFailingFixturesAreRefusedWhole(String fixture, BankFileFailureCategory category, Integer line,
        BankFileFormat format) {
        assertThatThrownBy(() -> parseFixture(fixture))
            .isInstanceOfSatisfying(BankFileContentException.class, refused -> {
                assertThat(refused.category()).isEqualTo(category);
                assertThat(refused.lineNumber()).isEqualTo(line);
                assertThat(refused.format()).isEqualTo(format);
            });
    }

    @Test
    void aTrailerMismatchSaysBothCounts() {
        assertThatThrownBy(() -> parseFixture("04-truncated.csv"))
            .hasMessage("trailer says 12, file has 7 data lines");
    }

    @Test
    void aByteOrderMarkAndCrlfLineEndingsAreAccepted() {
        String text = "﻿" + HEADER + "\r\n" + record(1) + "\r\n" + "TRAILER,1\r\n";

        ParsedBankFile parsed = parse("transactions_2026-11-02T0900.csv", text.getBytes(StandardCharsets.UTF_8));

        assertThat(parsed.lines()).singleElement().isInstanceOfSatisfying(SourceLine.Transaction.class,
            line -> assertThat(line.transaction().bankTransactionId()).isEqualTo("BTX-1"));
    }

    @Test
    void trailingBlankLinesAreIgnored() {
        assertThat(parse(file(HEADER, record(1), "TRAILER,1", "", "")).lines()).hasSize(1);
    }

    @Test
    void aQuotedLineIsMalformed() {
        String quoted = record(1).replace("SGD", "\"SGD\"");

        SourceLine line = parse(file(HEADER, quoted, "TRAILER,1")).lines().getFirst();

        assertThat(line).isInstanceOfSatisfying(SourceLine.Rejected.class, rejected -> {
            assertThat(rejected.lineNumber()).isEqualTo(2);
            assertThat(rejected.rejection().reason()).isEqualTo(TransactionRejectionReason.MALFORMED_LINE);
            assertThat(rejected.rejection().sourceRecordKey()).isNull();
        });
    }

    @Test
    void aLineOverTheLengthLimitIsMalformedAndTheRestStillParse() {
        String overlong = record(1).replace("BTX-1", "B".repeat(4100));

        ParsedBankFile parsed = parse(file(HEADER, overlong, record(2), "TRAILER,2"));

        assertThat(parsed.lines().getFirst()).isInstanceOfSatisfying(SourceLine.Rejected.class,
            rejected -> assertThat(rejected.rejection().reason()).isEqualTo(TransactionRejectionReason.MALFORMED_LINE));
        assertThat(parsed.lines().get(1)).isInstanceOf(SourceLine.Transaction.class);
    }

    @Test
    void aTrailerInTheMiddleIsAMalformedLineWithoutAKey() {
        ParsedBankFile parsed = parse(file(HEADER, record(1), "TRAILER,1", record(2), "TRAILER,3"));

        assertThat(parsed.lines().get(1)).isInstanceOfSatisfying(SourceLine.Rejected.class, rejected -> {
            assertThat(rejected.lineNumber()).isEqualTo(3);
            assertThat(rejected.rejection().reason()).isEqualTo(TransactionRejectionReason.MALFORMED_LINE);
            assertThat(rejected.rejection().sourceRecordKey()).isNull();
        });
    }

    @Test
    void moreDataLinesThanTheLimitAreRefusedBeforeAnyLineIsRead() {
        List<String> lines = new ArrayList<>();
        lines.add(HEADER);
        for (int i = 0; i < 100_001; i++) {
            lines.add("x");
        }
        lines.add("TRAILER,100001");

        assertThatThrownBy(() -> parse(file(lines.toArray(String[]::new))))
            .isInstanceOfSatisfying(BankFileContentException.class, refused -> {
                assertThat(refused.category()).isEqualTo(BankFileFailureCategory.FILE_TOO_LARGE);
                assertThat(refused.format()).isEqualTo(BankFileFormat.CSV_V1);
            });
    }

    @Test
    void theLimitItselfIsAllowed() {
        BankFileParser small = new BankFileParser(new SourceRecordValidator("CORE-BANK", "SG-TEST-ENTITY"), 2, 4096);

        assertThat(small.parse("a.csv", file(HEADER, record(1), record(2), "TRAILER,2")).lines()).hasSize(2);
        assertThatThrownBy(() -> small.parse("a.csv", file(HEADER, record(1), record(2), record(3), "TRAILER,3")))
            .isInstanceOfSatisfying(BankFileContentException.class,
                refused -> assertThat(refused.category()).isEqualTo(BankFileFailureCategory.FILE_TOO_LARGE));
    }

    @Test
    void badUtf8IsReportedAtItsLine() throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        content.write(file(HEADER, record(1), record(2)));
        content.write(new byte[] { 'B', (byte) 0xC3, (byte) 0x28, '\n' });
        content.write("TRAILER,3\n".getBytes(StandardCharsets.UTF_8));

        assertThatThrownBy(() -> parse(content.toByteArray()))
            .isInstanceOfSatisfying(BankFileContentException.class, refused -> {
                assertThat(refused.category()).isEqualTo(BankFileFailureCategory.INVALID_ENCODING);
                assertThat(refused.lineNumber()).isEqualTo(4);
            });
    }

    @Test
    void validUtf8OutsideAsciiIsNotAnEncodingProblem() {
        String named = record(1).replace("BTX-1", "BTX-é");

        assertThat(parse(file(HEADER, named, "TRAILER,1")).lines().getFirst()).isInstanceOf(SourceLine.Transaction.class);
    }

    @ParameterizedTest
    @CsvSource({ "transactions.txt", "transactions", "transactions.csv.gz" })
    void aNameNotEndingInCsvIsUnsupported(String name) {
        assertThatThrownBy(() -> parser.parse(name, file(HEADER, "TRAILER,0")))
            .isInstanceOfSatisfying(BankFileContentException.class, refused -> {
                assertThat(refused.category()).isEqualTo(BankFileFailureCategory.UNSUPPORTED_FORMAT);
                assertThat(refused.format()).isEqualTo(BankFileFormat.TEXT);
            });
    }

    @Test
    void anUpperCaseExtensionIsAccepted() {
        assertThat(parser.parse("TRANSACTIONS.CSV", file(HEADER, "TRAILER,0")).lines()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({ "'\n\n'", "' '" })
    void onlyBlankLinesOrAHeaderAloneAreRefused(String blank) {
        assertThatThrownBy(() -> parse(blank.getBytes(StandardCharsets.UTF_8)))
            .isInstanceOf(BankFileContentException.class);
        assertThatThrownBy(() -> parse(file(HEADER)))
            .isInstanceOfSatisfying(BankFileContentException.class, refused -> {
                assertThat(refused.category()).isEqualTo(BankFileFailureCategory.MISSING_TRAILER);
                assertThat(refused.lineNumber()).isNull();
            });
    }

    @Test
    void aHeaderInADifferentOrderIsInvalid() {
        String swapped = HEADER.replace("client_id,account_id", "account_id,client_id");

        assertThatThrownBy(() -> parse(file(swapped, "TRAILER,0")))
            .isInstanceOfSatisfying(BankFileContentException.class,
                refused -> assertThat(refused.category()).isEqualTo(BankFileFailureCategory.INVALID_HEADER));
    }

    @Test
    void noRefusalMessageEchoesARecordValue() {
        assertThatThrownBy(() -> parse(file(HEADER, record(1), "TRAILER,5")))
            .message().doesNotContain("BTX-1").doesNotContain("125.50");
    }

    private ParsedBankFile parseFixture(String name) throws IOException {
        return parser.parse(name, Files.readAllBytes(FIXTURES.resolve(name)));
    }

    private ParsedBankFile parse(byte[] content) {
        return parse("transactions_2026-11-02T0900.csv", content);
    }

    private ParsedBankFile parse(String name, byte[] content) {
        return parser.parse(name, content);
    }

    private static String record(int id) {
        return RECORD.formatted(id);
    }

    private static byte[] file(String... lines) {
        return (String.join("\n", lines) + "\n").getBytes(StandardCharsets.UTF_8);
    }
}
