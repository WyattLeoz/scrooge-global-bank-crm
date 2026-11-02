package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

import java.util.UUID;

/**
 * A file found under {@code processing/}: the run that claimed it, read from its location, and the
 * file. {@code runId} is null when the location does not name a run, which only a person moving
 * files by hand can cause.
 */
public record ClaimedBankFile(UUID runId, BankFile file) {

    public ClaimedBankFile {
        if (file == null) {
            throw new IllegalArgumentException("file is required");
        }
    }
}
