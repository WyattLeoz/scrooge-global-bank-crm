package com.scrooge.crm.usermanagement.domain.session;

import com.scrooge.crm.usermanagement.domain.*;

import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Ends one token-bound CRM session and records its one authoritative logout event. */
@Service
public class LogoutService {

    private final MutationAuthorizationService authorization;
    private final AuthorizationCheckService checks;
    private final SessionLifecycleService sessions;
    private final AuditAppendService audit;

    public LogoutService(
            MutationAuthorizationService authorization, AuthorizationCheckService checks,
            SessionLifecycleService sessions, AuditAppendService audit) {
        this.authorization = authorization;
        this.checks = checks;
        this.sessions = sessions;
        this.audit = audit;
    }

    /**
     * Does not accept a refresh token. The frontend revokes its own Cognito refresh token; this
     * transaction is the authoritative enforcement mechanism for CRM access.
     */
    @Transactional
    public void logout(SessionIdentity identity, CorrelationId correlationId) {
        Objects.requireNonNull(identity, "identity must not be null");
        Objects.requireNonNull(correlationId, "correlationId must not be null");

        // A first-request logout must establish its token family before it can end it. A
        // previously ended family may reach this route only for idempotent replay.
        AuthorizationDecision decision = checks.check(identity, SessionActivity.none(), correlationId);
        if (!decision.granted() && decision.denialReason() != AuthorizationDecision.DenialReason.SESSION_TERMINATED) {
            throw new ActorAuthorizationException(decision.denialReason());
        }
        CrmSession session = authorization.authorizeOwnLogout(identity);
        sessions.terminate(session.id(), SessionTerminationReason.LOGOUT);
        audit.append(
                AuditIdempotencyKey.forSession(AuditAction.LOGOUT_SUCCEEDED, identity),
                AuditAction.LOGOUT_SUCCEEDED,
                AuditOutcome.SUCCEEDED,
                session.userId(),
                session.userId(),
                correlationId,
                AuditPayload.empty());
    }
}
