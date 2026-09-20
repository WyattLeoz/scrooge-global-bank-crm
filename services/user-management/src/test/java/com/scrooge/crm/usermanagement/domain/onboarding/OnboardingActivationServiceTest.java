package com.scrooge.crm.usermanagement.domain.onboarding;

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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Activation changes only a still-pending, locked user whose bound subject is the token's, and audits
 * the completion exactly once.
 *
 * <p><b>The repository and audit journal are Mockito mocks</b>; the lock and the stored rows are
 * proven in {@code OnboardingApiIT}.
 */
class OnboardingActivationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");
    private static final CorrelationId CORRELATION = new CorrelationId("correlation-1");
    private static final String KEY = "request-key-1";

    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final OnboardingActivationService activation =
            new OnboardingActivationService(users, audit, Clock.fixed(NOW, ZoneOffset.UTC));

    private CrmUser lockedPending(String subject) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", Role.AGENT, NOW.minus(Duration.ofDays(1)));
        user.bindIdentitySubject(subject, NOW.minus(Duration.ofHours(1)));
        when(users.findAllByIdForUpdate(List.of(id))).thenReturn(List.of(user));
        return user;
    }

    private static SessionIdentity token(String subject) {
        return new SessionIdentity(subject, "family-1", NOW.minusSeconds(60));
    }

    @Test
    void aPendingUserIsActivatedAndItsCompletionAudited() {
        CrmUser user = lockedPending("sub-1");

        assertThat(activation.activate(user.id(), token("sub-1"), KEY, CORRELATION)).containsSame(user);

        assertThat(user.status()).isEqualTo(AccountStatus.ACTIVE);
        assertThat(user.onboardingCompletedAt()).isEqualTo(NOW);
        verify(audit).append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_ONBOARDING_COMPLETED, KEY),
                AuditAction.USER_ONBOARDING_COMPLETED,
                AuditOutcome.SUCCEEDED,
                user.id(),
                user.id(),
                CORRELATION,
                AuditPayload.of(AuditChangeSet.of(
                        new AuditChange(AuditField.ACCOUNT_STATUS, "PENDING", "ACTIVE"),
                        AuditChange.set(AuditField.ONBOARDING_COMPLETED_AT, NOW.toString()))));
    }

    @Test
    void aUserWhoIsNoLongerPendingIsLeftAloneAndNothingIsAudited() {
        CrmUser user = lockedPending("sub-1");
        user.activate("sub-1", NOW.minusSeconds(30));

        assertThat(activation.activate(user.id(), token("sub-1"), KEY, CORRELATION)).isEmpty();

        assertThat(user.onboardingCompletedAt()).isEqualTo(NOW.minusSeconds(30));
        verifyNoInteractions(audit);
    }

    @Test
    void aTokenForAnotherSubjectCannotActivateTheUser() {
        CrmUser user = lockedPending("sub-1");

        assertThatThrownBy(() -> activation.activate(user.id(), token("sub-2"), KEY, CORRELATION))
                .isInstanceOf(IllegalStateException.class);

        assertThat(user.status()).isEqualTo(AccountStatus.PENDING);
        verifyNoInteractions(audit);
    }
}
