package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.util.UUID;

/**
 * Serialises writes for one client: concurrent logs for the same client queue here, so each one
 * judges the contact rules against the attempts the previous one committed. Must be called inside
 * the write's transaction; the lock is released when it ends.
 */
public interface ClientLockPort {

    void lockForWrite(UUID clientId);
}
