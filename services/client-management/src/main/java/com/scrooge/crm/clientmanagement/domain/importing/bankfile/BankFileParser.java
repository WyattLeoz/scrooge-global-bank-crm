package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

import com.scrooge.crm.clientmanagement.domain.importing.SourceLine;
import com.scrooge.crm.clientmanagement.domain.importing.SourceRecordRejection;
import com.scrooge.crm.clientmanagement.domain.importing.SourceRecordValidator;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionRejectionReason;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a bank transaction file in CSV v1, with no I/O: bytes in, lines out.
 *
 * <p>
 * The whole file is checked before any line is used. It must be a non-empty {@code .csv} text file,
 * valid UTF-8 throughout (a leading BOM is allowed), start with the exact header and end with
 * {@code TRAILER,<n>}, where {@code n} counts the data lines. Lines end in LF or CRLF. A file that
 * fails any of these is refused whole with a {@link BankFileContentException}, so none of it is
 * saved.
 *
 * <p>
 * Each data line is then checked by itself. A line with a quote, the wrong number of fields, or over
 * the line length limit is rejected as {@code MALFORMED_LINE}; v1 has no quoting, since no field needs
 * a comma. A well-formed line goes through {@link SourceRecordValidator}, the same rules as the JSON
 * change stream. A rejected line keeps its line number; no value from it is kept.
 */
public final class BankFileParser {

    /** The exact CSV v1 header. */
    public static final String HEADER = String.join(",", SourceRecordValidator.FIELDS);

    private static final Pattern TRAILER = Pattern.compile("TRAILER,([0-9]{1,9})");
    private static final String TRAILER_PREFIX = "TRAILER";

    private final SourceRecordValidator validator;
    private final int maxRecords;
    private final int maxLineBytes;

    public BankFileParser(SourceRecordValidator validator, int maxRecords, int maxLineBytes) {
        if (validator == null || maxRecords < 1 || maxLineBytes < 1) {
            throw new IllegalArgumentException("validator and positive limits are required");
        }
        this.validator = validator;
        this.maxRecords = maxRecords;
        this.maxLineBytes = maxLineBytes;
    }

    public ParsedBankFile parse(String fileName, byte[] content) {
        BankFileFormat sniffed = BankFileFormatSniffer.sniff(content);
        if (sniffed == BankFileFormat.EMPTY) {
            throw new BankFileContentException(BankFileFailureCategory.EMPTY_FILE, null, sniffed,
                "the file has no content");
        }
        if (sniffed != BankFileFormat.TEXT) {
            throw new BankFileContentException(BankFileFailureCategory.UNSUPPORTED_FORMAT, null, sniffed,
                "the file content is " + sniffed + ", not CSV");
        }
        if (fileName == null || !fileName.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw new BankFileContentException(BankFileFailureCategory.UNSUPPORTED_FORMAT, null, sniffed,
                "the file name does not end in .csv");
        }

        List<String> lines = decodeLines(content);
        while (!lines.isEmpty() && lines.getLast().isEmpty()) {
            lines.removeLast();
        }
        if (lines.isEmpty()) {
            throw new BankFileContentException(BankFileFailureCategory.EMPTY_FILE, null, sniffed,
                "the file has only blank lines");
        }
        if (!HEADER.equals(lines.getFirst())) {
            throw new BankFileContentException(BankFileFailureCategory.INVALID_HEADER, 1, sniffed,
                "line 1 is not the CSV v1 header");
        }
        // From here the header has matched, so the file is reported as CSV v1 even when its body fails.
        int trailerLine = lines.size();
        Matcher trailer = TRAILER.matcher(lines.getLast());
        if (trailerLine == 1 || !trailer.matches()) {
            throw new BankFileContentException(BankFileFailureCategory.MISSING_TRAILER,
                trailerLine == 1 ? null : trailerLine, BankFileFormat.CSV_V1,
                "the last line is not TRAILER,<count>; the file has " + (trailerLine - 1)
                    + " lines after the header");
        }
        int dataLines = trailerLine - 2;
        int expected = Integer.parseInt(trailer.group(1));
        if (dataLines > maxRecords) {
            throw new BankFileContentException(BankFileFailureCategory.FILE_TOO_LARGE, null, BankFileFormat.CSV_V1,
                "the file has " + dataLines + " data lines, over the limit of " + maxRecords);
        }
        if (expected != dataLines) {
            throw new BankFileContentException(BankFileFailureCategory.RECORD_COUNT_MISMATCH, trailerLine,
                BankFileFormat.CSV_V1,
                "trailer says " + expected + ", file has " + dataLines + " data lines");
        }

        List<SourceLine> parsed = new ArrayList<>(dataLines);
        for (int index = 1; index < trailerLine - 1; index++) {
            parsed.add(parseLine(index + 1, lines.get(index)));
        }
        return new ParsedBankFile(parsed, expected, BankFileFormat.CSV_V1);
    }

    private SourceLine parseLine(int lineNumber, String line) {
        if (line.getBytes(StandardCharsets.UTF_8).length > maxLineBytes || line.indexOf('"') >= 0) {
            return malformed(lineNumber, null);
        }
        String[] fields = line.split(",", -1);
        if (fields.length != SourceRecordValidator.FIELDS.size()) {
            // A trailer that is not the last line, or any other line of the wrong shape. Its first
            // field is most likely the record's ID, kept as the rejection's key when it can be.
            String key = fields[0].startsWith(TRAILER_PREFIX) ? null : SourceRecordValidator.recordKey(fields[0]);
            return malformed(lineNumber, key);
        }
        SourceRecordValidator.Fields values = new SourceRecordValidator.Fields(fields[0], fields[1], fields[2],
            fields[3], fields[4], fields[5], fields[6], fields[7], fields[8], fields[9]);
        return switch (validator.validate(values)) {
            case SourceRecordValidator.Valid valid -> new SourceLine.Transaction(lineNumber, valid.transaction());
            case SourceRecordValidator.Invalid invalid -> new SourceLine.Rejected(lineNumber, invalid.rejection());
        };
    }

    private static SourceLine malformed(int lineNumber, String key) {
        return new SourceLine.Rejected(lineNumber, new SourceRecordRejection(key,
            TransactionRejectionReason.MALFORMED_LINE,
            SourceRecordValidator.sanitizedDetail(TransactionRejectionReason.MALFORMED_LINE)));
    }

    /**
     * Splits on LF, drops a CR before it, strips a leading BOM, and decodes each line as strict UTF-8.
     * Splitting on the byte is safe because no multi-byte UTF-8 sequence contains it.
     */
    private static List<String> decodeLines(byte[] content) {
        CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
        List<String> lines = new ArrayList<>();
        int start = BankFileFormatSniffer.hasBom(content) ? 3 : 0;
        int lineNumber = 1;
        for (int i = start; i <= content.length; i++) {
            if (i < content.length && content[i] != '\n') {
                continue;
            }
            int end = i > start && content[i - 1] == '\r' ? i - 1 : i;
            try {
                lines.add(decoder.decode(ByteBuffer.wrap(content, start, end - start)).toString());
            } catch (CharacterCodingException invalid) {
                throw new BankFileContentException(BankFileFailureCategory.INVALID_ENCODING, lineNumber,
                    BankFileFormat.TEXT, "line " + lineNumber + " is not valid UTF-8");
            }
            start = i + 1;
            lineNumber++;
        }
        return lines;
    }
}
