package com.scrooge.crm.usermanagement.domain.session;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.*;

import com.scrooge.crm.usermanagement.domain.authorization.*;

import com.scrooge.crm.usermanagement.domain.session.*;

import com.scrooge.crm.usermanagement.domain.audit.*;

import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Ends one token-bound CRM session and records its one authoritative logout event. */
@Service
public class LogoutService {

    private final MutationAuthorizationService authorization;
    private final SessionLifecycleService sessions;
    private final AuditAppendService audit;

    public LogoutService(
            MutationAuthorizationService authorization, SessionLifecycleService sessions, AuditAppendService audit) {
        this.authorization = authorization;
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
