package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * Raised when a page is committed against a checkpoint that another run already advanced. The
 * compare-and-set guard on the committed cursor means only one run advances a source checkpoint at a
 * time; the losing page commits nothing and the cursor is left unchanged.
 */
public class ConcurrentImportException extends RuntimeException {

    public ConcurrentImportException(String message) {
        super(message);
    }
}
