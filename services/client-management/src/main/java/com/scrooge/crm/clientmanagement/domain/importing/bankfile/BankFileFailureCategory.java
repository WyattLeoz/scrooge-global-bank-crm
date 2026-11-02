package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

/**
 * Why a bank file could not be imported, or could not be reached. The names are stored as the run's
 * failure category and sent as the completion audit's reason.
 */
public enum BankFileFailureCategory {
    /** The file has no bytes. */
    EMPTY_FILE,
    /** The file is not a {@code .csv} text file: a spreadsheet, XML, JSON, binary data or another extension. */
    UNSUPPORTED_FORMAT,
    /** A line is not valid UTF-8. */
    INVALID_ENCODING,
    /** The first line is not the CSV v1 header. */
    INVALID_HEADER,
    /** The last line is not {@code TRAILER,<count>}. */
    MISSING_TRAILER,
    /** The trailer's count differs from the data lines in the file. */
    RECORD_COUNT_MISMATCH,
    /** The bytes read differ from the checksum the file was stored with. */
    CHECKSUM_MISMATCH,
    /** The file is over the size or record limit. */
    FILE_TOO_LARGE,
    /** A different file already imported under this name. */
    FILE_NAME_REUSED,
    /** The same content already imported; the run is skipped, not failed. */
    DUPLICATE_FILE,
    /** The file store failed or could not be reached. */
    SOURCE_UNAVAILABLE,
    /** The file store did not answer in time. */
    TIMEOUT,
    /** The file store, or the key that encrypts it, refused this importer. */
    SOURCE_ACCESS_DENIED,
    /** The file store, or the file, does not exist. */
    SOURCE_NOT_FOUND,
    /** The run's runner stopped before it finished. */
    INTERRUPTED,
    /** An unexpected error inside the importer. */
    INTERNAL_FAILURE
}
