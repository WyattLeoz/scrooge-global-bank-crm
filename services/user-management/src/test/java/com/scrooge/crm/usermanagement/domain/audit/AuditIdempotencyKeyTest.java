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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class AuditIdempotencyKeyTest {

    private static final Instant AUTHENTICATED_AT = Instant.parse("2026-09-12T01:00:00Z");

    @Test
    void blankOrOverlongValuesAreRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> new AuditIdempotencyKey(" "));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new AuditIdempotencyKey("x".repeat(AuditIdempotencyKey.MAX_LENGTH + 1)));
    }

    @Test
    void theSameRequestReplayedProducesTheSameKey() {
        // This is what stops a client retry from appending a second audit record.
        AuditIdempotencyKey first = AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-1");
        AuditIdempotencyKey again = AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-1");

        assertThat(first).isEqualTo(again);
    }

    @Test
    void differentActionsWithinOneRequestStayDistinct() {
        assertThat(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-1"))
                .isNotEqualTo(AuditIdempotencyKey.forRequest(AuditAction.USER_DISABLED, "request-1"));
    }

    @Test
    void differentRequestsStayDistinct() {
        assertThat(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-1"))
                .isNotEqualTo(AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, "request-2"));
    }

    @Test
    void anOverlongCallerKeyStillFitsTheColumn() {
        AuditIdempotencyKey key =
                AuditIdempotencyKey.forRequest(AuditAction.USER_EMAIL_CHANGE_REQUESTED, "x".repeat(1024));

        assertThat(key.value().length()).isLessThanOrEqualTo(AuditIdempotencyKey.MAX_LENGTH);
    }

    @Test
    void aBlankCallerRequestKeyIsRejected() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> AuditIdempotencyKey.forRequest(AuditAction.USER_CREATED, " "));
    }

    @Test
    void oneSessionYieldsOneKeyHoweverManyTimesItIsAsked() {
        // UM-010's concurrent-first-request invariant and UM-014's repeated-logout
        // invariant both reduce to this: one session, one audit event.
        assertThat(AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, session("subject-1", "jti-1")))
                .isEqualTo(AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, session("subject-1", "jti-1")));
    }

    @Test
    void theAuthenticationTimeIsNotPartOfTheSessionKey() {
        // Otherwise one session could produce two keys, and a second login event.
        assertThat(AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED,
                new SessionIdentity("subject-1", "jti-1", Instant.parse("2026-09-12T01:00:00Z"))))
                .isEqualTo(AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED,
                        new SessionIdentity("subject-1", "jti-1", Instant.parse("2026-09-12T09:30:00Z"))));
    }

    @Test
    void differentSessionsAndDifferentSessionActionsStayDistinct() {
        AuditIdempotencyKey login = AuditIdempotencyKey.forSession(
                AuditAction.LOGIN_SUCCEEDED, session("subject-1", "jti-1"));

        assertThat(login).isNotEqualTo(
                AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, session("subject-1", "jti-2")));
        assertThat(login).isNotEqualTo(
                AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, session("subject-2", "jti-1")));
        // Login and logout share a session identity but are separate transitions.
        assertThat(login).isNotEqualTo(
                AuditIdempotencyKey.forSession(AuditAction.LOGOUT_SUCCEEDED, session("subject-1", "jti-1")));
    }

    @Test
    void sessionComponentsCannotCollideHoweverTheyAreSplit() {
        // Length prefixing is what makes this hold: a plain separator would only be safe
        // while no component could contain it, which is an assumption about Cognito's
        // formats that this code cannot enforce.
        assertThat(AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, session("ab", "c")))
                .isNotEqualTo(AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, session("a", "bc")));
    }

    @Test
    void aComponentContainingTheSeparatorCharacterStillCannotCollide() {
        // The case a plain unit-separator join would have got wrong.
        char unitSeparator = (char) 0x1f;
        assertThat(AuditIdempotencyKey.forSession(
                AuditAction.LOGIN_SUCCEEDED, session("ab" + unitSeparator, "c")))
                .isNotEqualTo(AuditIdempotencyKey.forSession(
                        AuditAction.LOGIN_SUCCEEDED, session("ab", unitSeparator + "c")));
    }

    @Test
    void aMissingSessionIdentityIsRejected() {
        // The identity validates its own components, so this is the only case left here.
        assertThatNullPointerException()
                .isThrownBy(() -> AuditIdempotencyKey.forSession(AuditAction.LOGIN_SUCCEEDED, null));
    }

    @Test
    void theOnlyWaysToObtainAKeyAreTheTwoNaturalKeyFactories() {
        // A key derived from a freshly generated value would satisfy the unique
        // constraint while providing no idempotency at all, so no such factory exists.
        // Asserting on the public static surface makes reintroducing one — the easy
        // mistake when a new caller has no obvious natural key — a build failure rather
        // than a quiet weakening of every "exactly once" guarantee downstream. Private
        // helpers are ignored so internal refactoring does not trip this.
        assertThat(AuditIdempotencyKey.class.getDeclaredMethods())
                .filteredOn(method -> Modifier.isStatic(method.getModifiers())
                        && Modifier.isPublic(method.getModifiers()))
                .extracting(Method::getName)
                .containsExactlyInAnyOrder("forRequest", "forSession");
    }

    private static SessionIdentity session(String subject, String originJti) {
        return new SessionIdentity(subject, originJti, AUTHENTICATED_AT);
    }
}
