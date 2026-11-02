package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

/**
 * One bank transaction file in the file store: its name as the bank gave it, where it is now, and
 * its size from the store's listing. Nothing here is read from the file's content.
 */
public record BankFile(String name, String objectKey, long sizeBytes) {

    public BankFile {
        if (name == null || name.isBlank() || objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("file name and object key are required");
        }
        if (sizeBytes < 0) {
            throw new IllegalArgumentException("file size must not be negative");
        }
    }
}
