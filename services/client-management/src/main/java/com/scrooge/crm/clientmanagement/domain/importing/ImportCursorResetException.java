package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * Raised when an operator attempts a cursor reset/rewind without an authorized actor or without a
 * reason. The action is refused before any checkpoint change, so an unauthorized or unexplained
 * attempt never mutates import state.
 */
public class ImportCursorResetException extends RuntimeException {

    public ImportCursorResetException(String message) {
        super(message);
    }
}
