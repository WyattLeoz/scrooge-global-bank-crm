package com.scrooge.crm.usermanagement.domain.authorization;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The authorisation check's decisions: which state grants, which denies, and what each path is
 * allowed to write.
 *
 * <p><b>Repositories and the lifecycle service are Mockito mocks.</b> Nothing here is evidence
 * of locking, the conditional update's database predicate or concurrent first requests; those
 * are proven against PostgreSQL in {@code SessionEstablishmentIT}.
 */
class AuthorizationCheckServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-12T01:00:00Z");
    private static final Instant AUTH_TIME = NOW.minusSeconds(60);
    private static final SessionIdentity IDENTITY = new SessionIdentity("subject-1", "family-1", AUTH_TIME);
    private static final CorrelationId CORRELATION = new CorrelationId("req-1");
    private static final SessionActivity QUALIFYING = new SessionActivity(true, true);
    private static final UUID SESSION_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final SessionPolicy POLICY = SessionPolicy.defaults();

    private final CrmSessionRepository sessions = mock(CrmSessionRepository.class);
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final SessionLifecycleService lifecycle = mock(SessionLifecycleService.class);
    private final AuthorizationCheckService service = new AuthorizationCheckService(
            sessions, users, lifecycle, POLICY, Clock.fixed(NOW, ZoneOffset.UTC));

    private static AuthorizationSnapshot snapshot(
            String subject, Instant authenticatedAt, Instant lastActivity, SessionStatus sessionStatus,
            AccountStatus accountStatus, UUID credentialTransitionId) {
        return new AuthorizationSnapshot(SESSION_ID, subject, authenticatedAt, lastActivity, sessionStatus,
                USER_ID, Role.AGENT, accountStatus, credentialTransitionId);
    }

    private static AuthorizationSnapshot valid() {
        return snapshot(IDENTITY.subject(), AUTH_TIME, NOW.minusSeconds(10), SessionStatus.ACTIVE, AccountStatus.ACTIVE, null);
    }

    private AuthorizationDecision check(SessionActivity activity) {
        return service.check(IDENTITY, activity, CORRELATION);
    }

    private void verifyNoActivityRecorded() {
        verify(sessions, never()).recordQualifyingActivity(any(), any(), any(), any());
    }

    @Nested
    class ExistingSession {

        private void existing(AuthorizationSnapshot snapshot) {
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti())).thenReturn(Optional.of(snapshot));
        }

        @Test
        void aValidSessionIsGrantedWithoutWritingAnything() {
            existing(valid());

            AuthorizationDecision decision = check(SessionActivity.none());

            assertThat(decision.granted()).isTrue();
            assertThat(decision.userId()).isEqualTo(USER_ID);
            assertThat(decision.role()).isEqualTo(Role.AGENT);
            verifyNoActivityRecorded();
            verifyNoInteractions(users, lifecycle);
        }

        @Test
        void aCheckWithoutAPageHiddenMarkClearsNothing() {
            existing(valid());

            check(SessionActivity.none());

            verify(sessions, never()).clearPageHidden(any());
        }

        @Test
        void anyRequestOnALiveSessionClearsItsPageHiddenMarkEvenWithoutActivity() {
            AuthorizationSnapshot hidden = new AuthorizationSnapshot(SESSION_ID, IDENTITY.subject(), AUTH_TIME,
                    NOW.minusSeconds(10), SessionStatus.ACTIVE, USER_ID, Role.AGENT, AccountStatus.ACTIVE, null,
                    NOW.minusSeconds(5));
            existing(hidden);

            assertThat(check(SessionActivity.none()).granted()).isTrue();

            verify(sessions).clearPageHidden(SESSION_ID);
            verifyNoActivityRecorded();
        }

        @Test
        void anExpiredSessionKeepsItsPageHiddenMarkForTheRecorder() {
            existing(new AuthorizationSnapshot(SESSION_ID, IDENTITY.subject(), AUTH_TIME,
                    NOW.minus(Duration.ofMinutes(31)), SessionStatus.ACTIVE, USER_ID, Role.AGENT, AccountStatus.ACTIVE,
                    null, NOW.minus(Duration.ofMinutes(32))));

            assertThat(check(QUALIFYING).denialReason()).isEqualTo(DenialReason.SESSION_EXPIRED_INACTIVITY);

            verify(sessions, never()).clearPageHidden(any());
        }

        @Test
        void anotherTokensRequestDoesNotClearTheMark() {
            existing(new AuthorizationSnapshot(SESSION_ID, "someone-else", AUTH_TIME, NOW.minusSeconds(10),
                    SessionStatus.ACTIVE, USER_ID, Role.AGENT, AccountStatus.ACTIVE, null, NOW.minusSeconds(5)));

            assertThat(check(SessionActivity.none()).granted()).isFalse();

            verify(sessions, never()).clearPageHidden(any());
        }

        @Test
        void aQualifyingCheckAdvancesTheDeadlineThroughTheConditionalUpdate() {
            existing(valid());
            when(sessions.recordQualifyingActivity(SESSION_ID, NOW,
                    NOW.minus(Duration.ofMinutes(30)), NOW.minus(Duration.ofHours(8)))).thenReturn(1);

            assertThat(check(QUALIFYING).granted()).isTrue();

            verify(sessions).recordQualifyingActivity(SESSION_ID, NOW,
                    NOW.minus(Duration.ofMinutes(30)), NOW.minus(Duration.ofHours(8)));
        }

        @Test
        void anEligibleRouteWithoutTheUserSignalNeverTouchesTheDeadline() {
            existing(valid());

            assertThat(check(new SessionActivity(true, false)).granted()).isTrue();

            verifyNoActivityRecorded();
        }

        @Test
        void aQualifyingCheckThatLostARaceToAnotherActivityUpdateIsGrantedFromTheRereadState() {
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti())).thenReturn(
                    Optional.of(valid()),
                    Optional.of(snapshot(IDENTITY.subject(), AUTH_TIME, NOW, SessionStatus.ACTIVE, AccountStatus.ACTIVE, null)));
            when(sessions.recordQualifyingActivity(any(), any(), any(), any())).thenReturn(0);

            assertThat(check(QUALIFYING).granted()).isTrue();

            // Decided again, but the request's activity is never counted a second time.
            verify(sessions, times(1)).recordQualifyingActivity(any(), any(), any(), any());
        }

        @Test
        void aQualifyingCheckThatLostARaceToALogoutIsDenied() {
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti())).thenReturn(
                    Optional.of(valid()),
                    Optional.of(snapshot(IDENTITY.subject(), AUTH_TIME, NOW.minusSeconds(10), SessionStatus.TERMINATED,
                            AccountStatus.ACTIVE, null)));
            when(sessions.recordQualifyingActivity(any(), any(), any(), any())).thenReturn(0);

            assertThat(check(QUALIFYING).denialReason()).isEqualTo(DenialReason.SESSION_TERMINATED);
        }

        @Test
        void aTerminatedSessionIsDeniedAndNeverReestablished() {
            existing(snapshot(IDENTITY.subject(), AUTH_TIME, NOW.minusSeconds(10), SessionStatus.TERMINATED,
                    AccountStatus.ACTIVE, null));

            assertThat(check(QUALIFYING).denialReason()).isEqualTo(DenialReason.SESSION_TERMINATED);

            verifyNoActivityRecorded();
            verifyNoInteractions(users, lifecycle);
        }

        @Test
        void aSessionAtItsInactivityDeadlineIsDeniedAndCannotReviveItself() {
            existing(snapshot(IDENTITY.subject(), AUTH_TIME, NOW.minus(Duration.ofMinutes(30)), SessionStatus.ACTIVE,
                    AccountStatus.ACTIVE, null));

            assertThat(check(QUALIFYING).denialReason()).isEqualTo(DenialReason.SESSION_EXPIRED_INACTIVITY);

            verifyNoActivityRecorded();
        }

        @Test
        void aSessionEstablishedForAnotherSubjectIsDenied() {
            existing(snapshot("another-subject", AUTH_TIME, NOW.minusSeconds(10), SessionStatus.ACTIVE,
                    AccountStatus.ACTIVE, null));

            assertThat(check(QUALIFYING).denialReason()).isEqualTo(DenialReason.SESSION_IDENTITY_MISMATCH);

            verifyNoActivityRecorded();
            verifyNoInteractions(users, lifecycle);
        }

        @Test
        void aTokenWhoseAuthenticationTimeDiffersFromTheSessionIsDenied() {
            existing(snapshot(IDENTITY.subject(), AUTH_TIME.minusSeconds(1), NOW.minusSeconds(10), SessionStatus.ACTIVE,
                    AccountStatus.ACTIVE, null));

            assertThat(check(SessionActivity.none()).denialReason()).isEqualTo(DenialReason.SESSION_IDENTITY_MISMATCH);
        }

        @Test
        void theAuthenticationTimeIsComparedAtDatabasePrecision() {
            existing(valid());

            AuthorizationDecision decision = service.check(
                    new SessionIdentity(IDENTITY.subject(), IDENTITY.originJti(), AUTH_TIME.plusNanos(500)),
                    SessionActivity.none(), CORRELATION);

            assertThat(decision.granted()).isTrue();
        }

        @Test
        void aDisabledAccountIsDeniedWithoutRecordingActivity() {
            existing(snapshot(IDENTITY.subject(), AUTH_TIME, NOW.minusSeconds(10), SessionStatus.ACTIVE,
                    AccountStatus.DISABLED, null));

            assertThat(check(QUALIFYING).denialReason()).isEqualTo(DenialReason.ACCOUNT_NOT_ACTIVE);

            verifyNoActivityRecorded();
        }

        @Test
        void aCredentialTransitionIsDeniedWithoutRecordingActivity() {
            existing(snapshot(IDENTITY.subject(), AUTH_TIME, NOW.minusSeconds(10), SessionStatus.ACTIVE,
                    AccountStatus.ACTIVE, UUID.randomUUID()));

            assertThat(check(QUALIFYING).denialReason()).isEqualTo(DenialReason.CREDENTIAL_TRANSITION_ACTIVE);

            verifyNoActivityRecorded();
        }
    }

    @Nested
    class FirstRequest {

        @BeforeEach
        void noSessionYet() {
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti())).thenReturn(Optional.empty());
        }

        private CrmUser activeUser() {
            CrmUser user = CrmUser.invite(USER_ID, "Ada", "Lovelace", "ada@example.test", Role.AGENT,
                    NOW.minus(Duration.ofDays(1)));
            user.activate(IDENTITY.subject(), NOW.minus(Duration.ofHours(23)));
            return user;
        }

        private void owner(CrmUser user) {
            when(users.findByCognitoSubForUpdate(IDENTITY.subject())).thenReturn(Optional.of(user));
        }

        @Test
        void anActiveUserHasASessionEstablishedAndIsGranted() {
            CrmUser user = activeUser();
            owner(user);
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti()))
                    .thenReturn(Optional.empty(), Optional.of(valid()));

            assertThat(check(SessionActivity.none()).granted()).isTrue();

            verify(lifecycle).establish(user, IDENTITY, CORRELATION);
        }

        @Test
        void aSubjectBoundToNoUserIsDeniedWithoutEstablishing() {
            when(users.findByCognitoSubForUpdate(IDENTITY.subject())).thenReturn(Optional.empty());

            assertThat(check(SessionActivity.none()).denialReason()).isEqualTo(DenialReason.ACCOUNT_UNKNOWN);

            verifyNoInteractions(lifecycle);
        }

        @Test
        void aSessionCreatedByAConcurrentFirstRequestIsUsedRatherThanDuplicated() {
            owner(activeUser());
            when(sessions.existsByOriginJti(IDENTITY.originJti())).thenReturn(true);
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti()))
                    .thenReturn(Optional.empty(), Optional.of(valid()));

            assertThat(check(SessionActivity.none()).granted()).isTrue();

            verifyNoInteractions(lifecycle);
        }

        @Test
        void aDisabledUserGetsNoSession() {
            CrmUser user = activeUser();
            user.disable(NOW.minus(Duration.ofHours(1)));
            owner(user);

            assertThat(check(SessionActivity.none()).denialReason()).isEqualTo(DenialReason.ACCOUNT_NOT_ACTIVE);

            verifyNoInteractions(lifecycle);
        }

        @Test
        void aNeverUsedTokenFromBeforeDisableCannotEstablishAfterReenable() {
            CrmUser user = activeUser();
            user.disable(NOW.minusSeconds(30));
            user.enable(NOW.minusSeconds(20));
            owner(user);
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti()))
                    .thenReturn(Optional.empty(), Optional.of(valid()));

            assertThat(check(SessionActivity.none()).denialReason()).isEqualTo(DenialReason.SESSION_TERMINATED);

            verifyNoInteractions(lifecycle);
        }

        @Test
        void aUserWithAPendingCredentialTransitionGetsNoSession() {
            CrmUser user = activeUser();
            user.beginCredentialTransition(UUID.randomUUID(), CredentialTransitionType.PASSWORD_RESET,
                    NOW.minus(Duration.ofMinutes(5)));
            owner(user);

            assertThat(check(SessionActivity.none()).denialReason())
                    .isEqualTo(DenialReason.CREDENTIAL_TRANSITION_ACTIVE);

            verifyNoInteractions(lifecycle);
        }

        @Test
        void aTokenAlreadyPastTheInactivityDeadlineGetsNoSession() {
            owner(activeUser());

            AuthorizationDecision decision = service.check(
                    new SessionIdentity(IDENTITY.subject(), IDENTITY.originJti(), NOW.minus(Duration.ofMinutes(30))),
                    SessionActivity.none(), CORRELATION);

            assertThat(decision.denialReason()).isEqualTo(DenialReason.SESSION_EXPIRED_INACTIVITY);
            verifyNoInteractions(lifecycle);
        }

        @Test
        void aTokenAlreadyPastTheAbsoluteDeadlineGetsNoSession() {
            owner(activeUser());

            AuthorizationDecision decision = service.check(
                    new SessionIdentity(IDENTITY.subject(), IDENTITY.originJti(), NOW.minus(Duration.ofHours(9))),
                    SessionActivity.none(), CORRELATION);

            assertThat(decision.denialReason()).isEqualTo(DenialReason.SESSION_EXPIRED_ABSOLUTE);
            verifyNoInteractions(lifecycle);
        }

        @Test
        void theTraceSaysThisCheckEstablishedTheSession() {
            owner(activeUser());
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti()))
                    .thenReturn(Optional.empty(), Optional.of(valid()));
            AuthorizationCheckTrace trace = new AuthorizationCheckTrace();

            service.check(IDENTITY, SessionActivity.none(), CORRELATION, trace);

            assertThat(trace.path()).isEqualTo(AuthorizationCheckTrace.Path.ESTABLISHED);
            assertThat(trace.bodyNanos()).isPositive().isGreaterThanOrEqualTo(trace.firstReadNanos());
        }

        @Test
        void theTraceSaysAConcurrentRequestEstablishedTheSession() {
            owner(activeUser());
            when(sessions.existsByOriginJti(IDENTITY.originJti())).thenReturn(true);
            when(sessions.findAuthorizationSnapshot(IDENTITY.originJti()))
                    .thenReturn(Optional.empty(), Optional.of(valid()));
            AuthorizationCheckTrace trace = new AuthorizationCheckTrace();

            service.check(IDENTITY, SessionActivity.none(), CORRELATION, trace);

            assertThat(trace.path()).isEqualTo(AuthorizationCheckTrace.Path.JOINED);
            assertThat(trace.establishNanos()).isZero();
        }

        @Test
        void theTraceSaysNoSessionWasCreatedForARefusal() {
            when(users.findByCognitoSubForUpdate(IDENTITY.subject())).thenReturn(Optional.empty());
            AuthorizationCheckTrace trace = new AuthorizationCheckTrace();

            service.check(IDENTITY, SessionActivity.none(), CORRELATION, trace);

            assertThat(trace.path()).isEqualTo(AuthorizationCheckTrace.Path.REFUSED);
        }
    }

    @Test
    void theTraceSaysAnExistingSessionTookTheCheapPath() {
        when(sessions.findAuthorizationSnapshot(IDENTITY.originJti())).thenReturn(Optional.of(valid()));
        AuthorizationCheckTrace trace = new AuthorizationCheckTrace();

        service.check(IDENTITY, SessionActivity.none(), CORRELATION, trace);

        assertThat(trace.path()).isEqualTo(AuthorizationCheckTrace.Path.EXISTING);
        assertThat(trace.lockWaitNanos()).isZero();
        verifyNoInteractions(users);
    }
}
