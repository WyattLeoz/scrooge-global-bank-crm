package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

/**
 * One invocation of the transaction import, which reads the bank's transaction files. The scheduled
 * task, the in-process timer and the local console all start imports through this.
 */
public interface TransactionImportRunner {

    ImportInvocation runImport();
}
