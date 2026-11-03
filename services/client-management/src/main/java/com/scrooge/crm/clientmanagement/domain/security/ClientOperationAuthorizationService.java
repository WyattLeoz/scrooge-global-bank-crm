package com.scrooge.crm.clientmanagement.domain.security;

import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Service;

@Service
public class ClientOperationAuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(ClientOperationAuthorizationService.class);

    private final CurrentUserAuthorizationPort authorization;
    private final AuthorizationAuditRecorder auditRecorder;
    private final LegalEntityContext legalEntity;

    public ClientOperationAuthorizationService(
        CurrentUserAuthorizationPort authorization,
        AuthorizationAuditRecorder auditRecorder,
        LegalEntityContext legalEntity
    ) {
        this.authorization = authorization;
        this.auditRecorder = auditRecorder;
        this.legalEntity = legalEntity;
    }

    public Actor authorizeApiRequest(
        AccessTokenIdentity identity,
        boolean userInitiated,
        String correlationId
    ) {
        return authorizeApiRequest(identity, userInitiated, correlationId, false);
    }

    public Actor authorizeApiRequest(AccessTokenIdentity identity, boolean userInitiated,
                                     String correlationId, boolean readOnly) {
        return authorize(identity, userInitiated, legalEntity.id(), correlationId, readOnly);
    }

    public Actor reauthorizeRead(Actor actor, String resourceLegalEntityId, String correlationId) {
        return reauthorize(actor, resourceLegalEntityId, correlationId, false, true);
    }

    public Actor authorizeReassignment(AccessTokenIdentity identity, boolean userInitiated, String correlationId) {
        Actor actor = authorize(identity, userInitiated, legalEntity.id(), correlationId, true);
        if (!actor.isAdministrator()) throw new ClientForbiddenException();
        return actor;
    }

    public Actor reauthorizeReassignment(Actor actor, String correlationId) {
        Actor current = reauthorizeRead(actor, actor.legalEntityId(), correlationId);
        if (!current.isAdministrator()) throw new ClientForbiddenException();
        return current;
    }

    /**
     * GDPR erasure is an Admin's change, unlike every other client mutation, which only an Agent makes.
     * Like a reassignment it takes the live Admin decision (the read rule lets an Admin through) and then
     * refuses anyone who is not an Admin now.
     */
    public Actor authorizeErasure(AccessTokenIdentity identity, boolean userInitiated, String correlationId) {
        Actor actor = authorize(identity, userInitiated, legalEntity.id(), correlationId, true);
        if (!actor.isAdministrator()) throw new ClientForbiddenException();
        return actor;
    }

    public Actor reauthorizeErasure(Actor actor, String correlationId) {
        Actor current = reauthorize(actor, actor.legalEntityId(), correlationId, true, true);
        if (!current.isAdministrator()) throw new ClientForbiddenException();
        return current;
    }

    public Actor reauthorizeMutation(Actor actor, String resourceLegalEntityId, String correlationId) {
        return reauthorize(actor, resourceLegalEntityId, correlationId, true, false);
    }

    private Actor reauthorize(Actor actor, String resourceLegalEntityId, String correlationId, boolean userInitiated, boolean readOnly) {
        AccessTokenIdentity identity = new AccessTokenIdentity(
            actor.subject(),
            actor.originJti(),
            actor.authTime(),
            actor.clientId(),
            actor.scopes()
        );
        return authorize(identity, userInitiated, resourceLegalEntityId, correlationId, readOnly);
    }

    private Actor authorize(
        AccessTokenIdentity identity,
        boolean userInitiated,
        String resourceLegalEntityId,
        String correlationId,
        boolean readOnly
    ) {
        AuthorizationDecision decision;
        try {
            decision = authorization.check(AuthorizationCheck.forApiRequest(identity, userInitiated));
        } catch (AuthorizationDependencyException exception) {
            // The caller only sees a 503, so say here why the request was refused.
            log.warn("User Management did not confirm the caller, so the request is refused: {} ({})", exception.reason(),
                NestedExceptionUtils.getMostSpecificCause(exception).getClass().getSimpleName());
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
        if (decision.role() != UserRole.AGENT && !(readOnly
            && (decision.role() == UserRole.ADMIN || decision.role() == UserRole.ROOT_ADMIN))) {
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
            legalEntity.id(),
            decision.role()
        );
    }

    private void audit(
        String actorReference,
        String correlationId,
        AuthorizationAuditOutcome outcome,
        String reason
    ) {
        auditRecorder.record(actorReference, correlationId, outcome, reason);
    }
}
