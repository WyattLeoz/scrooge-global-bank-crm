package com.scrooge.crm.usermanagement.domain.user;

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

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;

import java.time.Clock;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * First- and last-name edits: an administrator's on another user, and anyone's on themselves.
 *
 * <p>Each runs in its own transaction. {@link MutationAuthorizationService} rechecks the actor and
 * the target under lock first, and only the row it returns is changed. The change and its
 * {@link AuditAction#USER_PROFILE_UPDATED} record commit together; a rename to the current names
 * changes nothing and records nothing. Only first and last name are reachable from here - the
 * operation has no path to email, role, status or ID.
 *
 * <p>A refusal is not audited: the confirmed name-edit policy audits the actor, target and name
 * changes, and requires denied-attempt records only for other workflows.
 *
 * <p>Replay: the audit record is keyed on the caller's {@code Idempotency-Key}. Replaying a
 * completed rename finds the names already applied and returns the user unchanged; reusing a key
 * for different names is refused by the audit journal, and nothing commits.
 */
@Service
public class UserProfileService {

    private final MutationAuthorizationService authorization;
    private final AuditAppendService audit;
    private final Clock clock;

    public UserProfileService(MutationAuthorizationService authorization, AuditAppendService audit, Clock clock) {
        this.authorization = authorization;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional
    public CrmUser renameUser(Actor actor, UUID targetUserId, UserName name, String requestKey, CorrelationId correlationId) {
        AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.UPDATE_USER_NAME, targetUserId);
        return rename(authorized.actor(), authorized.target(), name, requestKey, correlationId);
    }

    @Transactional
    public CrmUser renameOwn(Actor actor, UserName name, String requestKey, CorrelationId correlationId) {
        CrmUser self = authorization.authorizeOwn(actor, UserOperation.UPDATE_OWN_NAME);
        return rename(self, self, name, requestKey, correlationId);
    }

    private CrmUser rename(CrmUser actingUser, CrmUser target, UserName name, String requestKey, CorrelationId correlationId) {
        AuditChangeSet changes = changesBetween(target, name);
        if (changes.isEmpty()) {
            return target;
        }
        target.renameTo(name.firstName(), name.lastName(), clock.instant());
        audit.append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_PROFILE_UPDATED, requestKey),
                AuditAction.USER_PROFILE_UPDATED,
                AuditOutcome.SUCCEEDED,
                actingUser.id(),
                target.id(),
                correlationId,
                AuditPayload.of(changes));
        return target;
    }

    private static AuditChangeSet changesBetween(CrmUser user, UserName name) {
        AuditChangeSet changes = AuditChangeSet.empty();
        if (!user.firstName().equals(name.firstName())) {
            changes = changes.with(new AuditChange(AuditField.FIRST_NAME, user.firstName(), name.firstName()));
        }
        if (!user.lastName().equals(name.lastName())) {
            changes = changes.with(new AuditChange(AuditField.LAST_NAME, user.lastName(), name.lastName()));
        }
        return changes;
    }
}
