package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Serializes the local reset, seed and import operations so an import can never commit partway
 * through a reset and leave partially cleared state. A second concurrent request is refused with a
 * conflict instead of running.
 */
@Component
@Profile("local-console")
public class LocalOperationLock {

    private final ReentrantLock lock = new ReentrantLock();

    public <T> T exclusive(Supplier<T> action) {
        if (!lock.tryLock()) {
            throw new LocalOperationInProgressException();
        }
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }

    public void exclusive(Runnable action) {
        exclusive(() -> {
            action.run();
            return null;
        });
    }

    boolean locked() {
        return lock.isLocked();
    }
}
