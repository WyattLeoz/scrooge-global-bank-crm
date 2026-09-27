package com.scrooge.crm.clientmanagement.domain;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class ClientOperationAuthorizationService {

    private final CurrentUserAuthorizationPort authorization;
    private final AuthorizationAuditOutboxPort auditOutbox;
    private final LegalEntityContext legalEntity;
    private final Clock clock;

    public ClientOperationAuthorizationService(
        CurrentUserAuthorizationPort authorization,
        AuthorizationAuditOutboxPort auditOutbox,
        LegalEntityContext legalEntity,
        Clock clock
    ) {
        this.authorization = authorization;
        this.auditOutbox = auditOutbox;
        this.legalEntity = legalEntity;
        this.clock = clock;
    }

    public Actor authorizeApiRequest(
        AccessTokenIdentity identity,
        boolean userInitiated,
        String correlationId
    ) {
        return authorize(identity, userInitiated, legalEntity.id(), correlationId);
    }

    public Actor reauthorizeMutation(Actor actor, String resourceLegalEntityId, String correlationId) {
        AccessTokenIdentity identity = new AccessTokenIdentity(
            actor.subject(),
            actor.originJti(),
            actor.authTime(),
            actor.clientId(),
            actor.scopes()
        );
        return authorize(identity, true, resourceLegalEntityId, correlationId);
    }

    private Actor authorize(
        AccessTokenIdentity identity,
        boolean userInitiated,
        String resourceLegalEntityId,
        String correlationId
    ) {
        AuthorizationDecision decision;
        try {
            decision = authorization.check(AuthorizationCheck.forApiRequest(identity, userInitiated));
        } catch (AuthorizationDependencyException exception) {
            audit(identity.subject(), correlationId, AuthorizationAuditOutcome.FAILED, exception.reason().name());
            throw new DependencyUnavailableException("User Management");
        }

        if (!decision.granted()) {
            audit(identity.subject(), correlationId, AuthorizationAuditOutcome.DENIED, decision.denialReason().name());
            if (decision.denialReason().requiresReauthentication()) {
                throw new CurrentSessionRejectedException();
            }
            throw new ClientForbiddenException();
        }
        if (decision.role() != UserRole.AGENT) {
            audit(decision.userId().toString(), correlationId, AuthorizationAuditOutcome.DENIED,
                AuthorizationFailureReason.ROLE_NOT_AGENT.name());
            throw new ClientForbiddenException();
        }
        if (decision.accountStatus() != UserAccountStatus.ACTIVE) {
            audit(decision.userId().toString(), correlationId, AuthorizationAuditOutcome.DENIED,
                AuthorizationFailureReason.ACCOUNT_NOT_ACTIVE.name());
            throw new ClientForbiddenException();
        }
        if (!legalEntity.id().equals(resourceLegalEntityId)) {
            audit(decision.userId().toString(), correlationId, AuthorizationAuditOutcome.DENIED,
                AuthorizationFailureReason.ENTITY_MISMATCH.name());
            throw new ClientForbiddenException();
        }

        return new Actor(
            identity.subject(),
            identity.originJti(),
            identity.authTime(),
            identity.clientId(),
            identity.scopes(),
            decision.userId(),
            legalEntity.id()
        );
    }

    private void audit(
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
