package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

/** Thrown when another local fixture/import operation already holds the exclusive local lock. */
public class LocalOperationInProgressException extends RuntimeException {

    public LocalOperationInProgressException() {
        super("Another local fixture or import operation is already running");
    }
}
