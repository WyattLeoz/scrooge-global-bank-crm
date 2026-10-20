package com.scrooge.crm.clientmanagement.domain.audit;

import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persists sanitized authorization outcomes in an independent transaction so a denied protected
 * operation cannot roll its own audit intent back while propagating the denial.
 */
@Service
public class AuthorizationAuditRecorder {

    private final AuthorizationAuditOutboxPort auditOutbox;
    private final LegalEntityContext legalEntity;
    private final Clock clock;

    public AuthorizationAuditRecorder(
        AuthorizationAuditOutboxPort auditOutbox,
        LegalEntityContext legalEntity,
        Clock clock
    ) {
        this.auditOutbox = auditOutbox;
        this.legalEntity = legalEntity;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(
        String actorReference,
        String correlationId,
        AuthorizationAuditOutcome outcome,
        String reason
    ) {
        UUID eventId = UUID.randomUUID();
        Instant occurredAt = clock.instant();
        try {
            auditOutbox.append(new AuthorizationAuditEvent(
                eventId,
                "authorization:" + eventId,
                correlationId,
                legalEntity.id(),
                actorReference,
                outcome,
                reason,
                occurredAt
            ));
        } catch (RuntimeException exception) {
            throw new DependencyUnavailableException("Authorization audit persistence");
        }
    }
}
