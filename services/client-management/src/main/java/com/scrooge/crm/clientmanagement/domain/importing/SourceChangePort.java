package com.scrooge.crm.clientmanagement.domain.importing;

/**
 * Reads one bounded page of the external core-banking change stream. A {@code null} cursor requests
 * the first page; a non-null cursor is passed through verbatim as an opaque value. Envelope-level
 * failures raise {@link CoreBankingException} so the caller can fail the page without advancing the
 * committed cursor.
 */
public interface SourceChangePort {

    SourceChangePage fetchPage(String cursor);
}
