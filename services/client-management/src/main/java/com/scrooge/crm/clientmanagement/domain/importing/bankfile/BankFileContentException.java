package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

/**
 * A bank file's content failed a whole-file check, so none of it is imported. It names the category,
 * the line at fault when there is one, what the content was recognised as, and a safe detail that
 * holds counts at most, never a value from the file.
 */
public class BankFileContentException extends RuntimeException {

    private final BankFileFailureCategory category;
    private final Integer lineNumber;
    private final BankFileFormat format;

    public BankFileContentException(BankFileFailureCategory category, Integer lineNumber, BankFileFormat format,
        String safeDetail) {
        super(safeDetail);
        this.category = category;
        this.lineNumber = lineNumber;
        this.format = format;
    }

    public BankFileFailureCategory category() {
        return category;
    }

    /** The line at fault, the header being line 1, or null when no one line is. */
    public Integer lineNumber() {
        return lineNumber;
    }

    public BankFileFormat format() {
        return format;
    }
}
