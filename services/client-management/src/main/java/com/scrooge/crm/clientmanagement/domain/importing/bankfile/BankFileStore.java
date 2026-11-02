package com.scrooge.crm.clientmanagement.domain.importing.bankfile;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Where the bank drops transaction files and where the importer files them away. A file arrives in
 * {@code inbound/}, is claimed into {@code processing/<runId>/}, and ends in
 * {@code processed/<yyyy>/<MM>/<dd>/} or {@code failed/<yyyy>/<MM>/<dd>/}, or back in
 * {@code inbound/} to be tried again. Callers move files only while they hold the import lock; the
 * import run, not the location, records what was done.
 *
 * <p>
 * Every failure is a {@link BankFileSourceException} with a safe category.
 */
public interface BankFileStore {

    /** Where a finished file goes. */
    enum Destination {
        PROCESSED,
        FAILED
    }

    /** Up to {@code max} files waiting in {@code inbound/}, in ascending name order. */
    List<BankFile> list(int max);

    /** Moves an inbound file to {@code processing/<runId>/<name>} and returns it there. */
    BankFile claim(BankFile inbound, UUID runId);

    /**
     * The whole content of a claimed file, checked against the checksum it was stored with when there
     * is one. A file over {@code maxBytes} is refused as {@code FILE_TOO_LARGE} before it is read.
     */
    byte[] read(BankFile file, long maxBytes);

    /**
     * Moves a claimed file to its destination under the day given, with {@code <name>.result.json}
     * beside it when {@code result} is not null.
     */
    void finish(BankFile claimed, Destination destination, LocalDate day, byte[] result);

    /** Moves a claimed file back to {@code inbound/} so a later run tries it again. */
    void returnToInbox(BankFile claimed);

    /** Every file under {@code processing/}, with the run that claimed it. */
    List<ClaimedBankFile> inProcessing();
}
