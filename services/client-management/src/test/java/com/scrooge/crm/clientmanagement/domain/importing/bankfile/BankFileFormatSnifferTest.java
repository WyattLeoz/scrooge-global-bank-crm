package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** A file is recognised by its bytes, not its name. */
class BankFileFormatSnifferTest {

    @Test
    void noBytesAreEmpty() {
        assertThat(BankFileFormatSniffer.sniff(new byte[0])).isEqualTo(BankFileFormat.EMPTY);
        assertThat(BankFileFormatSniffer.sniff(null)).isEqualTo(BankFileFormat.EMPTY);
    }

    @ParameterizedTest
    @CsvSource({
        "'<?xml version=\"1.0\"?><a/>', XML",
        "'  \n<transactions/>', XML",
        "'{\"items\":[]}', JSON",
        "'\r\n[1,2]', JSON",
        "'bank_transaction_id,client_id', TEXT",
        "'TRAILER,0', TEXT",
        "'PK but text', TEXT"
    })
    void textIsRecognisedByItsFirstCharacter(String content, BankFileFormat expected) {
        assertThat(BankFileFormatSniffer.sniff(content.getBytes(StandardCharsets.UTF_8))).isEqualTo(expected);
    }

    @Test
    void aByteOrderMarkIsSkippedBeforeTheFirstCharacter() {
        assertThat(BankFileFormatSniffer.sniff(withBom("<a/>"))).isEqualTo(BankFileFormat.XML);
        assertThat(BankFileFormatSniffer.sniff(withBom("bank_transaction_id"))).isEqualTo(BankFileFormat.TEXT);
        assertThat(BankFileFormatSniffer.hasBom(withBom(""))).isTrue();
        assertThat(BankFileFormatSniffer.hasBom("x".getBytes(StandardCharsets.UTF_8))).isFalse();
    }

    @ParameterizedTest
    @CsvSource({ "3", "5", "7" })
    void aZipIsASpreadsheet(byte marker) {
        assertThat(BankFileFormatSniffer.sniff(new byte[] { 'P', 'K', marker, (byte) (marker + 1), 0, 0 }))
            .isEqualTo(BankFileFormat.XLSX);
    }

    @Test
    void aNulByteNearTheStartIsBinary() {
        byte[] content = "bank_transaction_id\0".getBytes(StandardCharsets.UTF_8);
        assertThat(BankFileFormatSniffer.sniff(content)).isEqualTo(BankFileFormat.BINARY);

        byte[] late = new byte[9000];
        java.util.Arrays.fill(late, (byte) 'a');
        late[8999] = 0;
        assertThat(BankFileFormatSniffer.sniff(late)).isEqualTo(BankFileFormat.TEXT);
    }

    @ParameterizedTest
    @CsvSource({
        "01-successful.csv, TEXT",
        "06-unsupported-format.xml, XML",
        "06b-unsupported-format.xlsx, XLSX",
        "06c-xlsx-named.csv, XLSX",
        "07b-zero-bytes.csv, EMPTY"
    })
    void theDemoFixturesAreWhatTheirScenarioSays(String fixture, BankFileFormat expected) throws IOException {
        assertThat(BankFileFormatSniffer.sniff(Files.readAllBytes(Path.of("demo/transaction-scenarios", fixture))))
            .isEqualTo(expected);
    }

    private static byte[] withBom(String text) {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] content = new byte[body.length + 3];
        content[0] = (byte) 0xEF;
        content[1] = (byte) 0xBB;
        content[2] = (byte) 0xBF;
        System.arraycopy(body, 0, content, 3, body.length);
        return content;
    }
}
