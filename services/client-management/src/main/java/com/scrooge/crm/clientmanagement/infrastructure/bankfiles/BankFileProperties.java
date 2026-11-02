package com.scrooge.crm.clientmanagement.infrastructure.bankfiles;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Trusted configuration for importing bank transaction files ({@code crm.bank-files.*}). The store is
 * an S3 bucket ({@code s3}) or, for local runs and tests, a directory ({@code directory}); only the
 * chosen store's location is required, and only when a file import is actually started, so a service
 * that never imports starts without either. The source system and legal entity say whose files these
 * are. The limits bound one file and one run.
 */
@ConfigurationProperties("crm.bank-files")
public record BankFileProperties(
    Store store,
    String bucket,
    String region,
    String directory,
    String sourceSystem,
    String legalEntityId,
    long maxFileBytes,
    int maxRecords,
    int maxLineBytes,
    int maxFilesPerRun,
    int chunkSize,
    int maxAttempts
) {

    public static final long DEFAULT_MAX_FILE_BYTES = 10L * 1024 * 1024;
    public static final int DEFAULT_MAX_RECORDS = 100_000;
    public static final int DEFAULT_MAX_LINE_BYTES = 4096;
    public static final int DEFAULT_MAX_FILES_PER_RUN = 20;
    public static final int DEFAULT_CHUNK_SIZE = 500;
    public static final int DEFAULT_MAX_ATTEMPTS = 3;

    /** Where the files are kept. */
    public enum Store {
        S3,
        DIRECTORY
    }

    public BankFileProperties {
        if (store == null) {
            store = Store.DIRECTORY;
        }
        if (sourceSystem == null || sourceSystem.isBlank()) {
            sourceSystem = "CORE-BANK";
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("Bank file legal entity ID is required");
        }
        maxFileBytes = maxFileBytes > 0 ? maxFileBytes : DEFAULT_MAX_FILE_BYTES;
        maxRecords = maxRecords > 0 ? maxRecords : DEFAULT_MAX_RECORDS;
        maxLineBytes = maxLineBytes > 0 ? maxLineBytes : DEFAULT_MAX_LINE_BYTES;
        maxFilesPerRun = maxFilesPerRun > 0 ? maxFilesPerRun : DEFAULT_MAX_FILES_PER_RUN;
        chunkSize = chunkSize > 0 ? chunkSize : DEFAULT_CHUNK_SIZE;
        maxAttempts = maxAttempts > 0 ? maxAttempts : DEFAULT_MAX_ATTEMPTS;
    }

    /** The bucket, which an S3 store requires. */
    public String requiredBucket() {
        if (bucket == null || bucket.isBlank()) {
            throw new IllegalStateException("CRM_BANK_FILES_BUCKET is required when the bank file store is s3");
        }
        return bucket;
    }

    /** The directory, which a directory store requires. */
    public String requiredDirectory() {
        if (directory == null || directory.isBlank()) {
            throw new IllegalStateException(
                "CRM_BANK_FILES_DIRECTORY is required when the bank file store is directory");
        }
        return directory;
    }
}
