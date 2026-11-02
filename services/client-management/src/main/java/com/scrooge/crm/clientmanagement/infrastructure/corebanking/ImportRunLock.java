package com.scrooge.crm.clientmanagement.infrastructure.corebanking;

import java.util.Optional;

/**
 * Lets one import run at a time for a source system and legal entity, whichever process starts it:
 * the scheduled import task, or a Client Management task's in-process timer. The runner that does not
 * get the lock skips; the run holding it is already importing the same changes.
 */
public interface ImportRunLock {

    /** The lock, or empty when another run holds it. */
    Optional<Held> tryAcquire(String sourceSystem, String legalEntityId);

    /** A held lock; closing it lets the next run in. */
    interface Held extends AutoCloseable {

        @Override
        void close();
    }
}
