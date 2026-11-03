package com.scrooge.crm.engagementoutreach.domain.erasure;

import com.scrooge.crm.engagementoutreach.domain.attempt.ClientLockPort;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasurePort.Erased;
import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Applies Client Management's erasure of a client to Outreach's rows, in one transaction and under
 * the same per-client lock as attempt logging, so a log already in progress for the client commits
 * before the notes are removed.
 *
 * <p>No outbox event is written. The audit record of the erasure is Client Management's
 * {@code CLIENT_ERASED}, and the shared audit store accepts no Outreach action for it.
 */
@Service
public class ClientErasureService {

    /** @param erased what was changed; {@link Erased#NOTHING} unless {@code applied} */
    public record Outcome(boolean applied, Erased erased) {

        static Outcome otherEntity() {
            return new Outcome(false, Erased.NOTHING);
        }
    }

    private final ClientLockPort locks;
    private final ClientErasurePort rows;
    private final OutreachEntity entity;
    private final TransactionTemplate transaction;

    public ClientErasureService(ClientLockPort locks, ClientErasurePort rows, OutreachEntity entity,
            TransactionTemplate transaction) {
        this.locks = locks;
        this.rows = rows;
        this.entity = entity;
        this.transaction = transaction;
    }

    /** An erasure for a legal entity this deployment does not serve is not applied. */
    public Outcome erase(ClientErasure erasure) {
        String served = entity.entity();
        if (!served.equals(erasure.legalEntityId())) {
            return Outcome.otherEntity();
        }
        return transaction.execute(status -> {
            locks.lockForWrite(erasure.clientId());
            return new Outcome(true, rows.erase(erasure.clientId(), served));
        });
    }
}
