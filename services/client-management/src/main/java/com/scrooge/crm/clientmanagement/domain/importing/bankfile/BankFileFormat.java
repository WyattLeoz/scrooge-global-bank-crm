package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

/**
 * What a bank file's content was recognised as. Only {@code CSV_V1} is imported; {@code TEXT} is
 * text that has not (yet) been shown to be a CSV v1 file.
 */
public enum BankFileFormat {
    CSV_V1,
    XLSX,
    XML,
    JSON,
    BINARY,
    TEXT,
    EMPTY
}
