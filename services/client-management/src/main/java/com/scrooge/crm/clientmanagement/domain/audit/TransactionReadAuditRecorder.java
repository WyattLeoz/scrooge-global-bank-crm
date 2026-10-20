package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadAction;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadIntent;
import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists sanitized transaction read audit intent in an independent transaction. A denied or
 * dependency-failed read must not roll its own audit intent back while propagating the denial, and
 * a successful read must have committed audit intent before its response is returned.
 *
 * <p>
 * The record excludes amounts, descriptions, secrets, and raw source payloads. Persistence failure
 * fails the protected operation closed via {@link DependencyUnavailableException}.
 */
@Service
public class TransactionReadAuditRecorder {

    static final String AUTHORIZATION_UNAVAILABLE = "AUTHORIZATION_UNAVAILABLE";
    public static final String RESOURCE_UNAVAILABLE = "RESOURCE_UNAVAILABLE";

    private final TransactionReadAuditOutboxRepository outbox;
    private final LegalEntityContext legalEntity;
    private final Clock clock;

    public TransactionReadAuditRecorder(
        TransactionReadAuditOutboxRepository outbox,
        LegalEntityContext legalEntity,
        Clock clock
    ) {
        this.outbox = outbox;
        this.legalEntity = legalEntity;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(TransactionReadIntent intent) {
        UUID eventId = UUID.randomUUID();
        try {
            outbox.save(new TransactionReadAuditOutbox(
                eventId,
                "transaction-read:" + eventId,
                intent.correlationId(),
                intent.actorReference(),
                intent.clientId(),
                intent.accountId(),
                intent.transactionId(),
                legalEntity.id(),
                intent.action(),
                intent.outcome(),
                intent.reasonCategory(),
                clock.instant()
            ));
        } catch (RuntimeException exception) {
            throw new DependencyUnavailableException("Transaction read audit persistence");
        }
    }

    /**
     * Records a read that could not be authorized because the User Management decision dependency
     * was unavailable. The response is still failed closed, but the attempt is durably captured so
     * the authorization-dependency failure is not lost.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAuthorizationFailure(
        String actorReference,
        TransactionReadAction action,
        UUID clientId,
        UUID accountId,
        UUID transactionId,
        String correlationId
    ) {
        record(new TransactionReadIntent(actorReference, action, TransactionReadAuditOutcome.FAILED,
            AUTHORIZATION_UNAVAILABLE, clientId, accountId, transactionId, correlationId));
    }

    /**
     * Records a read whose resource could not be resolved in this deployment (absent or cross-entity
     * account or transaction). This is a {@code TRANSACTION_READ} denial scoped to the resource that
     * could not be identified.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordResourceUnavailable(
        String actorReference,
        UUID clientId,
        UUID accountId,
        UUID transactionId,
        String correlationId
    ) {
        record(new TransactionReadIntent(actorReference, TransactionReadAction.TRANSACTION_READ,
            TransactionReadAuditOutcome.DENIED, RESOURCE_UNAVAILABLE, clientId, accountId, transactionId,
            correlationId));
    }
}
