package com.scrooge.crm.usermanagement.api.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;
import com.scrooge.crm.usermanagement.domain.onboarding.OnboardingIncompleteException;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.ReauthenticationRequiredException;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.promotion.IneligibleTransferTargetException;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;
import java.sql.SQLException;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.web.bind.MissingRequestHeaderException;

/**
 * Status, problem code and disclosure for the authorisation outcomes a mutation can end in, and
 * for requests too malformed to reach a controller.
 *
 * <p>Calls the advice methods directly: what matters here is the mapping and that no detail names
 * the operation, the target's state, the user ID or the submitted input, not Spring MVC's dispatch
 * to the advice.
 */
class GlobalExceptionHandlerTest {

    private static final UUID USER_ID = UUID.fromString("44444444-4444-4444-4444-444444444444");

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void anOperationTheActorMayNotPerformIsForbiddenWithoutNamingIt() {
        ProblemDetail problem = handler.handleNotPermitted(new OperationNotPermittedException(UserOperation.DELETE_USER));

        assertThat(problem.getStatus()).isEqualTo(403);
        assertThat(problem.getProperties()).containsEntry("code", "FORBIDDEN");
        assertThat(problem.getDetail()).doesNotContain("DELETE");
    }

    @Test
    void anIneligibleReceivingAgentIsAConflictThatNamesNoCandidate() {
        ProblemDetail problem = handler.handleIneligibleTransferTarget(new IneligibleTransferTargetException());

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "INELIGIBLE_TRANSFER_TARGET");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void anUnknownUserIsNotFound() {
        ProblemDetail problem = handler.handleUserNotFound(new UserNotFoundException(USER_ID));

        assertThat(problem.getStatus()).isEqualTo(404);
        assertThat(problem.getProperties()).containsEntry("code", "USER_NOT_FOUND");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void anUnknownAuditEventIsNotFound() {
        ProblemDetail problem = handler.handleAuditEventNotFound(new AuditEventNotFoundException(USER_ID));

        assertThat(problem.getStatus()).isEqualTo(404);
        assertThat(problem.getProperties()).containsEntry("code", "AUDIT_EVENT_NOT_FOUND");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void aMutationOnADeletedUserConflicts() {
        ProblemDetail problem = handler.handleUserDeleted(new UserDeletedException(USER_ID));

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "USER_DELETED");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void aLifecycleActionTheTargetsStatusDoesNotAllowConflictsWithoutNamingTheStatus() {
        ProblemDetail problem = handler.handleUserStatusConflict(new UserStatusConflictException(USER_ID));

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "USER_STATUS_CONFLICT");
        assertThat(problem.getDetail())
                .doesNotContain(USER_ID.toString())
                .doesNotContain("ACTIVE").doesNotContain("DISABLED").doesNotContain("PENDING");
    }

    @Test
    void anActorWhoseSessionEndedMidRequestMustSignInAgain() {
        ResponseEntity<ProblemDetail> response =
                handler.handleActorAuthorization(new ActorAuthorizationException(DenialReason.SESSION_TERMINATED));

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertThat(response.getBody().getProperties()).containsEntry("code", "SESSION_INVALID");
        assertThat(response.getBody().getDetail()).doesNotContain("TERMINATED");
    }

    @Test
    void anActorWhoseAccountChangedMidRequestIsForbidden() {
        ResponseEntity<ProblemDetail> response =
                handler.handleActorAuthorization(new ActorAuthorizationException(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThat(response.getStatusCode().value()).isEqualTo(403);
        assertThat(response.getBody().getProperties()).containsEntry("code", "FORBIDDEN");
        assertThat(response.getBody().getDetail()).doesNotContain("ACCOUNT");
    }

    @Test
    void aSensitiveOperationWithoutFreshAuthenticationRequiresSignInAgain() {
        ResponseEntity<ProblemDetail> response = handler.handleReauthenticationRequired(new ReauthenticationRequiredException());

        assertThat(response.getStatusCode().value()).isEqualTo(401);
        assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo("Bearer");
        assertThat(response.getBody().getProperties()).containsEntry("code", "REAUTHENTICATION_REQUIRED");
        assertThat(response.getBody().getDetail()).doesNotContain("recent");
    }

    @Test
    void anUnreadableBodyIsABadRequestThatDoesNotEchoTheInput() {
        ProblemDetail problem = handler.handleMalformedRequest(new HttpMessageNotReadableException(
                "Unrecognized property \"role\" with value ROOT_ADMIN", new MockHttpInputMessage(new byte[0])));

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).hasToString("urn:crm:problem:validation-failed");
        assertThat(problem.getDetail()).doesNotContain("role").doesNotContain("ROOT_ADMIN");
    }

    @Test
    void aMissingRequiredHeaderIsABadRequest() throws NoSuchMethodException {
        MethodParameter parameter = new MethodParameter(
                GlobalExceptionHandlerTest.class.getDeclaredMethod("headerProbe", String.class), 0);

        ProblemDetail problem = handler.handleMalformedRequest(new MissingRequestHeaderException("Idempotency-Key", parameter));

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).hasToString("urn:crm:problem:validation-failed");
    }

    @Test
    void aReservedEmailConflictsWithoutEchoingAnyAddress() {
        ProblemDetail problem = handler.handleEmailUnavailable(new EmailUnavailableException());

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "EMAIL_UNAVAILABLE");
        assertThat(problem.getDetail()).doesNotContain("@");
    }

    @Test
    void resendingForAUserWhoIsNoLongerPendingConflicts() {
        ProblemDetail problem = handler.handleUserNotPending(new UserNotPendingException(USER_ID));

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "USER_NOT_PENDING");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void incompleteProviderSetupConflictsAndLeavesTheCallerToFinishIt() {
        ProblemDetail problem = handler.handleOnboardingIncomplete(new OnboardingIncompleteException(USER_ID));

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "ONBOARDING_INCOMPLETE");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void anUnavailableIdentityProviderFailsClosedAsServiceUnavailable() {
        ProblemDetail problem = handler.handleIdentityProviderUnavailable(
                new IdentityProviderUnavailableException("PROVIDER_UNREACHABLE"));

        assertThat(problem.getStatus()).isEqualTo(503);
        assertThat(problem.getProperties()).containsEntry("code", "IDENTITY_PROVIDER_UNAVAILABLE");
        assertThat(problem.getDetail()).doesNotContain("PROVIDER_UNREACHABLE");
    }

    @Test
    void aUniqueConstraintViolationConflictsWithoutQuotingTheConflictingKey() {
        ProblemDetail problem = handler.handleIntegrityViolation(new DataIntegrityViolationException(
                "could not execute statement", new SQLException(
                        "ERROR: duplicate key value violates unique constraint \"uq_crm_user_email_normalized\" "
                                + "Detail: Key (email_normalized)=(ada@bank.com) already exists.", "23505")));

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getType()).hasToString("urn:crm:problem:conflicting-state");
        assertThat(problem.getDetail()).doesNotContain("ada@bank.com").doesNotContain("email_normalized");
    }

    @Test
    void anyOtherConstraintViolationIsAnInternalErrorRatherThanAClientConflict() {
        ProblemDetail problem = handler.handleIntegrityViolation(new DataIntegrityViolationException(
                "could not execute statement", new SQLException(
                        "ERROR: null value in column \"email\" of relation \"crm_user\" violates not-null constraint", "23502")));

        assertThat(problem.getStatus()).isEqualTo(500);
        assertThat(problem.getType()).hasToString("urn:crm:problem:internal-error");
        assertThat(problem.getDetail()).doesNotContain("email").doesNotContain("crm_user");
    }

    @SuppressWarnings("unused")
    private void headerProbe(String idempotencyKey) {
    }
    @Test
    void verificationSecretFailureIsAServiceOutageWithoutLeakingProviderDetails() {
        ProblemDetail problem = handler.handleVerificationServiceUnavailable(
                new com.scrooge.crm.usermanagement.domain.VerificationServiceUnavailableException(
                        new RuntimeException("sensitive resource and provider context")));
        assertThat(problem.getStatus()).isEqualTo(503);
        assertThat(problem.getProperties()).containsEntry("code", "VERIFICATION_SERVICE_UNAVAILABLE");
        assertThat(problem.getTitle()).isEqualTo("Email verification unavailable");
        assertThat(problem.getDetail()).doesNotContain("sensitive", "resource", "provider context");
    }

}
