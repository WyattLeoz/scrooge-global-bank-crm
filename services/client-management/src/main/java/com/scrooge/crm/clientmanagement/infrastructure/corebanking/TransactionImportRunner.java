package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

/**
 * One invocation of the transaction import, from whichever source is configured: bank files, or the
 * transitional JSON change stream. The scheduled task, the in-process timer and the local console all
 * start imports through this, so they follow {@code crm.transaction-import.source}.
 */
public interface TransactionImportRunner {

    ImportInvocation runImport();
}
