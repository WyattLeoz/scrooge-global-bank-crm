package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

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
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Coordinates Cognito reset completion with authoritative local session invalidation. */
@Service
public class PasswordResetCompletionService {
    private final IdentityProviderPort provider;
    private final ResetTransitionTransaction transitions;

    public PasswordResetCompletionService(IdentityProviderPort provider, ResetTransitionTransaction transitions) {
        this.provider = provider;
        this.transitions = transitions;
    }

    public void complete(String email, String code, String newPassword, CorrelationId correlationId) {
        ResetTransition transition = transitions.begin(email);
        CredentialOperationResult result = provider.confirmPasswordReset(transition.userId(), code, newPassword);
        switch (result.outcome()) {
            case SUCCEEDED -> provider.signOutEverywhere(transitions.complete(transition.id(), correlationId));
            case PASSWORD_POLICY_REJECTED -> {
                transitions.reject(transition.id());
                throw new PasswordPolicyException();
            }
            case RESET_CODE_INVALID, REJECTED -> {
                transitions.reject(transition.id());
                throw new ResetCodeInvalidException();
            }
            case TRANSIENT_FAILURE -> throw new IdentityProviderUnavailableException(result.code());
        }
    }

    @Service
    public static class ResetTransitionTransaction {
        private final CrmUserRepository users;
        private final SessionLifecycleService sessions;
        private final AuditAppendService audit;
        private final Clock clock;

        public ResetTransitionTransaction(CrmUserRepository users, SessionLifecycleService sessions,
                AuditAppendService audit, Clock clock) {
            this.users = users;
            this.sessions = sessions;
            this.audit = audit;
            this.clock = clock;
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public ResetTransition begin(String email) {
            CrmUser user = users.findByEmailNormalizedForUpdate(CrmUser.normalizeEmail(Objects.requireNonNull(email, "email")))
                    .filter(this::eligible).orElseThrow(ResetCodeInvalidException::new);
            UUID id = UUID.randomUUID();
            user.beginCredentialTransition(id, CredentialTransitionType.PASSWORD_RESET, clock.instant().truncatedTo(ChronoUnit.MICROS));
            return new ResetTransition(id, user.id());
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public UUID complete(UUID transitionId, CorrelationId correlationId) {
            CrmUser user = users.findByCredentialTransitionIdForUpdate(transitionId)
                    .orElseThrow(ResetCodeInvalidException::new);
            sessions.terminateAllForUser(user.id(), SessionTerminationReason.PASSWORD_RESET_COMPLETED);
            user.clearCredentialTransition(transitionId, clock.instant().truncatedTo(ChronoUnit.MICROS));
            audit.append(AuditIdempotencyKey.forRequest(AuditAction.PASSWORD_RESET_COMPLETED, transitionId.toString()),
                    AuditAction.PASSWORD_RESET_COMPLETED, AuditOutcome.SUCCEEDED, user.id(), user.id(), correlationId,
                    AuditPayload.empty());
            return user.id();
        }

        @Transactional(propagation = Propagation.REQUIRES_NEW)
        public void reject(UUID transitionId) {
            users.findByCredentialTransitionIdForUpdate(transitionId)
                    .ifPresent(user -> user.clearCredentialTransition(transitionId, clock.instant().truncatedTo(ChronoUnit.MICROS)));
        }

        private boolean eligible(CrmUser user) {
            return (user.status() == AccountStatus.ACTIVE || user.status() == AccountStatus.DISABLED)
                    && user.role() != Role.ROOT_ADMIN && user.credentialTransitionId() == null;
        }
    }

    private record ResetTransition(UUID id, UUID userId) {
    }
}
