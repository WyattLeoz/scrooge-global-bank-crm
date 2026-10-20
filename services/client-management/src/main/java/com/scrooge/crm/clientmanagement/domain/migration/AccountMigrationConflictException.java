package com.scrooge.crm.clientmanagement.domain.migration;

/**
 * Raised when a source row conflicts with already-verified or already-present target data. Carries
 * the offending identifier so the run fails visibly and an operator can investigate; the conflict is
 * never resolved by overwriting the target.
 */
public class AccountMigrationConflictException extends RuntimeException {

    private final String identifier;

    public AccountMigrationConflictException(String identifier, String message) {
        super(message);
        this.identifier = identifier;
    }

    /** The source/target identifier that conflicted, safe to report to an operator. */
    public String identifier() {
        return identifier;
    }
}
