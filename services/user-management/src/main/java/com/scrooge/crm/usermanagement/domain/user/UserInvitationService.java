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

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandClaimService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandSettlement;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.identity.IdentityDispatchResult;
import com.scrooge.crm.usermanagement.domain.identity.IdentityOutcome;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProfile;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;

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
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Invitations: creating a pending user and resending their invitation.
 *
 * <p>Each runs in its own transaction, rechecked by {@link MutationAuthorizationService} first. The
 * local change, its {@link IdentityCommandService identity command} and its audit record commit
 * together or not at all; the provider is reached only afterwards, by the dispatcher. Nothing here
 * handles a credential: Cognito generates and delivers the temporary password.
 *
 * <p><b>Email reservation.</b> The pre-check gives an authorised administrator a clean refusal, and is
 * deliberately taken after the permission recheck so nobody else can probe addresses. It is not the
 * guarantee: a concurrent creation for the same address passes it too, then loses on
 * {@code uq_crm_user_email_normalized} at the flushed insert, and its transaction rolls back whole.
 *
 * <p><b>Replay.</b> A repeated {@code Idempotency-Key} finds the first attempt through its audit key
 * and appends the same content again, which the audit journal refuses if the actor or the details
 * differ; the identity command is then found under its own key, so no second user or provider call
 * is ever produced.
 */
@Service
public class UserInvitationService {

    private final MutationAuthorizationService authorization;
    private final CrmUserRepository users;
    private final IdentityCommandService identityCommands;
    private final IdentityCommandOutboxRepository identityCommandOutbox;
    private final AuditAppendService audit;
    private final AuditOutboxRepository auditOutbox;
    private final CrmEmailReservationRepository reservations;
    private final Clock clock;

    public UserInvitationService(
            MutationAuthorizationService authorization,
            CrmUserRepository users,
            IdentityCommandService identityCommands,
            IdentityCommandOutboxRepository identityCommandOutbox,
            AuditAppendService audit,
            AuditOutboxRepository auditOutbox,
            CrmEmailReservationRepository reservations,
            Clock clock) {
        this.authorization = authorization;
        this.users = users;
        this.identityCommands = identityCommands;
        this.identityCommandOutbox = identityCommandOutbox;
        this.audit = audit;
        this.auditOutbox = auditOutbox;
        this.reservations = reservations;
        this.clock = clock;
    }

    /** Invites a pending user and returns the command that will provision them at the provider. */
    @Transactional
    public IdentityCommandOutbox create(Actor actor, NewUser newUser, String requestKey, CorrelationId correlationId) {
        CrmUser actingUser = authorization.authorizeCreation(actor, newUser.role());
        AuditIdempotencyKey auditKey = AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, requestKey);
        AuditPayload payload = creationPayload(newUser);

        Optional<AuditOutbox> earlier = auditOutbox.findByIdempotencyKey(auditKey.value());
        if (earlier.isPresent()) {
            UUID createdUserId = earlier.get().targetUserId();
            audit.append(auditKey, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                    actingUser.id(), createdUserId, correlationId, payload);
            // Read, not enqueued: the command committed with this audit record, and enqueue would lock the
            // created user's row after the actor's session row - inverting the user-rows-then-session order
            // every mutation shares, and deadlocking against a concurrent change to that user.
            return identityCommandOutbox.findByIdempotencyKey(
                            IdentityCommandKey.once(IdentityCommandType.CREATE_USER, createdUserId).value())
                    .orElseThrow(() -> new IllegalStateException("a user creation was audited without its identity command"));
        }

        if (users.existsByEmailNormalized(CrmUser.normalizeEmail(newUser.email()))) {
            throw new EmailUnavailableException();
        }
        // Flushed, so a concurrent winner's reservation surfaces here; and the returned instance is the
        // managed one, because an assigned ID makes save a merge.
        CrmUser created = users.saveAndFlush(CrmUser.invite(UUID.randomUUID(), newUser.name().firstName(),
                newUser.name().lastName(), newUser.email(), newUser.role(), clock.instant().truncatedTo(ChronoUnit.MICROS)));
        reservations.saveAndFlush(CrmEmailReservation.retained(created.email(), created.id(),
                clock.instant().truncatedTo(ChronoUnit.MICROS)));
        IdentityCommandOutbox command = identityCommands.enqueue(created.id(), IdentityCommandType.CREATE_USER,
                IdentityCommandKey.once(IdentityCommandType.CREATE_USER, created.id()));
        audit.append(auditKey, AuditAction.USER_CREATED, AuditOutcome.SUCCEEDED,
                actingUser.id(), created.id(), correlationId, payload);
        return command;
    }

    /**
     * Resends a pending user's invitation: Cognito replaces the temporary password and restarts its
     * one-day validity. An expired invitation needs nothing else - the user stays pending and keeps
     * the email reservation.
     *
     * <p>Permission follows creation ({@link UserPermissionPolicy}); a deleted target is refused by the
     * recheck. A replay under the same key returns the original command even if the user has since
     * onboarded - the dispatcher supersedes a resend for a user who is no longer pending, so replaying
     * it can never reach the provider.
     */
    @Transactional
    public IdentityCommandOutbox resend(Actor actor, UUID targetUserId, String requestKey, CorrelationId correlationId) {
        AuthorizedTarget authorized = authorization.authorize(actor, UserOperation.RESEND_INVITATION, targetUserId);
        CrmUser target = authorized.target();
        IdentityCommandKey commandKey = IdentityCommandKey.forRequest(IdentityCommandType.RESEND_INVITATION, target.id(), requestKey);

        boolean replay = identityCommandOutbox.findByIdempotencyKey(commandKey.value()).isPresent();
        if (!replay && target.status() != AccountStatus.PENDING) {
            throw new UserNotPendingException(target.id());
        }
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.USER_INVITATION_RESENT, requestKey),
                AuditAction.USER_INVITATION_RESENT, AuditOutcome.SUCCEEDED,
                authorized.actor().id(), target.id(), correlationId, AuditPayload.empty());
        return identityCommands.enqueue(target.id(), IdentityCommandType.RESEND_INVITATION, commandKey);
    }

    /** Built from the request alone, so a replay re-derives exactly the first attempt's payload. */
    static AuditPayload creationPayload(NewUser newUser) {
        return AuditPayload.of(AuditChangeSet.of(
                AuditChange.set(AuditField.FIRST_NAME, newUser.name().firstName()),
                AuditChange.set(AuditField.LAST_NAME, newUser.name().lastName()),
                AuditChange.set(AuditField.EMAIL, newUser.email()),
                AuditChange.set(AuditField.ROLE, newUser.role().name()),
                AuditChange.set(AuditField.ACCOUNT_STATUS, AccountStatus.PENDING.name())));
    }
}
