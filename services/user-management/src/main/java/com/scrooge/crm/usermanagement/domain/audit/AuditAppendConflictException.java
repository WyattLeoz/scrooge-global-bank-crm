package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import java.util.UUID;

/**
 * One idempotency key was offered for two different audit events.
 *
 * <p>Raised when a replayed operation carries content that does not match the record
 * the first attempt already committed. The existing record is never modified: an audit
 * record that a later request could rewrite is not an audit record.
 *
 * <p>Extends {@link IllegalStateException} deliberately, for two effects that are both
 * required rather than convenient. First, it is a {@link RuntimeException}, so it marks
 * the surrounding business transaction for rollback - the service could not durably
 * accept an auditable operation, so the business change must not commit. That is a
 * pre-commit failure, not reversal of an already committed operation. Second,
 * {@code GlobalExceptionHandler} already maps {@code IllegalStateException} to 409 with
 * a deliberately generic body, which is the correct answer here: the request was
 * well-formed and the stored state disallowed it. A dedicated handler would add a file
 * and change nothing observable.
 *
 * <p>The message names only the action and the server-minted event ID. That handler
 * logs the exception, so neither the payload nor the idempotency key may appear: the
 * payload is audit content, and a key from
 * {@link AuditIdempotencyKey#forSession} is a stable fold of
 * {@code (subject, origin_jti)} and therefore a pseudonym of a session identifier,
 * which must never reach a log line.
 */
public class AuditAppendConflictException extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    private final UUID existingEventId;

    public AuditAppendConflictException(AuditAction action, UUID existingEventId) {
        super("an audit record already exists for this operation with different content: action "
                + action + ", existing event " + existingEventId);
        this.existingEventId = existingEventId;
    }

    /**
     * The event already recorded under the offered key.
     *
     * <p>Carried so that an operator, or the later reconciliation work, can find the
     * retained record without parsing the message.
     */
    public UUID existingEventId() {
        return existingEventId;
    }
}
