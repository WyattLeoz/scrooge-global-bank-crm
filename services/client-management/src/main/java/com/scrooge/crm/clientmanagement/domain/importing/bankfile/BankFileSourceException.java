package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

/**
 * The file store failed: it could not be listed or read, or timed out. Its message is a
 * fixed, safe sentence; it never holds an object key, credential, or file content.
 */
public class BankFileSourceException extends RuntimeException {

    private final BankFileFailureCategory category;

    public BankFileSourceException(BankFileFailureCategory category, String safeMessage) {
        super(safeMessage);
        this.category = category;
    }

    public BankFileSourceException(BankFileFailureCategory category, String safeMessage, Throwable cause) {
        super(safeMessage, cause);
        this.category = category;
    }

    public BankFileFailureCategory category() {
        return category;
    }
}
