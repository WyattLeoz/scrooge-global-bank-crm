package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

/**
 * Recognises what a file's bytes are, whatever the file is called: a spreadsheet saved with a
 * {@code .csv} name is still a spreadsheet. Only the first bytes are looked at.
 */
public final class BankFileFormatSniffer {

    private static final int SNIFF_BYTES = 8192;

    private BankFileFormatSniffer() {
    }

    /**
     * {@code EMPTY} for no bytes; {@code XLSX} for a zip ({@code PK}), which an XLSX file is;
     * {@code BINARY} for NUL bytes; {@code XML} or {@code JSON} by the first character after any BOM
     * and whitespace; otherwise {@code TEXT}.
     */
    public static BankFileFormat sniff(byte[] content) {
        if (content == null || content.length == 0) {
            return BankFileFormat.EMPTY;
        }
        if (content.length >= 4 && content[0] == 'P' && content[1] == 'K'
            && (content[2] == 3 || content[2] == 5 || content[2] == 7)) {
            return BankFileFormat.XLSX;
        }
        int end = Math.min(content.length, SNIFF_BYTES);
        for (int i = 0; i < end; i++) {
            if (content[i] == 0) {
                return BankFileFormat.BINARY;
            }
        }
        int start = hasBom(content) ? 3 : 0;
        for (int i = start; i < end; i++) {
            byte b = content[i];
            if (b == ' ' || b == '\t' || b == '\r' || b == '\n') {
                continue;
            }
            if (b == '<') {
                return BankFileFormat.XML;
            }
            if (b == '{' || b == '[') {
                return BankFileFormat.JSON;
            }
            break;
        }
        return BankFileFormat.TEXT;
    }

    static boolean hasBom(byte[] content) {
        return content.length >= 3 && (content[0] & 0xFF) == 0xEF && (content[1] & 0xFF) == 0xBB
            && (content[2] & 0xFF) == 0xBF;
    }
}
