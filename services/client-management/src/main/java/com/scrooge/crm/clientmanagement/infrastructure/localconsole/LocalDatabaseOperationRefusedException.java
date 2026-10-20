package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

/** Thrown when a destructive local operation is refused because the target database is not the dedicated validation database. */
public class LocalDatabaseOperationRefusedException extends RuntimeException {

    public LocalDatabaseOperationRefusedException(String message) {
        super(message);
    }
}
