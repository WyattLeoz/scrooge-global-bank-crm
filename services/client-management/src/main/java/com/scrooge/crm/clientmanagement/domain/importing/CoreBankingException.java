package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * A page-level core-banking failure. Envelope corruption, unsupported media types, authentication
 * failures, timeouts, and source unavailability are surfaced through this type and its
 * {@link CoreBankingFailureCategory}, so the import worker can mark a run failed and leave the
 * committed cursor unchanged. The message and category never contain tokens, secrets, or payloads.
 */
public class CoreBankingException extends RuntimeException {

    private final CoreBankingFailureCategory category;

    public CoreBankingException(CoreBankingFailureCategory category, String message) {
        super(message);
        this.category = category;
    }

    public CoreBankingException(CoreBankingFailureCategory category, String message, Throwable cause) {
        super(message, cause);
        this.category = category;
    }

    public CoreBankingFailureCategory category() {
        return category;
    }
}
