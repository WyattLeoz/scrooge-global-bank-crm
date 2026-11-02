package com.scrooge.crm.clientmanagement.infrastructure.config;

/**
 * Where transactions are imported from, chosen by {@code crm.transaction-import.source}
 * ({@code CRM_TRANSACTION_IMPORT_SOURCE}): bank files ({@code files}, the default), or the
 * transitional JSON change stream over HTTP ({@code api}), kept for one release. Only the chosen
 * source's beans are built, so the other source's settings are never required.
 */
public final class TransactionImportSource {

    public static final String PROPERTY = "crm.transaction-import.source";
    public static final String FILES = "files";
    public static final String API = "api";

    private TransactionImportSource() {
    }
}
