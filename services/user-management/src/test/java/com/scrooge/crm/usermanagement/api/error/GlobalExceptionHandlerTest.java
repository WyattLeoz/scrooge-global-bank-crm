package com.scrooge.crm.usermanagement.api.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import java.sql.SQLException;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.FORBIDDEN, UserOperation.DELETE_USER)).getBody();

        assertThat(problem.getStatus()).isEqualTo(403);
        assertThat(problem.getProperties()).containsEntry("code", "FORBIDDEN");
        assertThat(problem.getDetail()).doesNotContain("DELETE");
    }

    @Test
    void anIneligibleReceivingAgentIsAConflictThatNamesNoCandidate() {
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.INELIGIBLE_TRANSFER_TARGET)).getBody();

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "INELIGIBLE_TRANSFER_TARGET");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void anUnknownUserIsNotFound() {
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.USER_NOT_FOUND, USER_ID)).getBody();

        assertThat(problem.getStatus()).isEqualTo(404);
        assertThat(problem.getProperties()).containsEntry("code", "USER_NOT_FOUND");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void anUnknownAuditEventIsNotFound() {
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.AUDIT_EVENT_NOT_FOUND, USER_ID)).getBody();

        assertThat(problem.getStatus()).isEqualTo(404);
        assertThat(problem.getProperties()).containsEntry("code", "AUDIT_EVENT_NOT_FOUND");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void aMutationOnADeletedUserConflicts() {
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.USER_DELETED, USER_ID)).getBody();

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "USER_DELETED");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void aLifecycleActionTheTargetsStatusDoesNotAllowConflictsWithoutNamingTheStatus() {
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.USER_STATUS_CONFLICT, USER_ID)).getBody();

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
        ResponseEntity<ProblemDetail> response = handler.handleProblem(new ProblemException(Problem.REAUTHENTICATION_REQUIRED));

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
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.EMAIL_UNAVAILABLE)).getBody();

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "EMAIL_UNAVAILABLE");
        assertThat(problem.getDetail()).doesNotContain("@");
    }

    @Test
    void resendingForAUserWhoIsNoLongerPendingConflicts() {
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.USER_NOT_PENDING, USER_ID)).getBody();

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "USER_NOT_PENDING");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void incompleteProviderSetupConflictsAndLeavesTheCallerToFinishIt() {
        ProblemDetail problem = handler.handleProblem(new ProblemException(Problem.ONBOARDING_INCOMPLETE, USER_ID)).getBody();

        assertThat(problem.getStatus()).isEqualTo(409);
        assertThat(problem.getProperties()).containsEntry("code", "ONBOARDING_INCOMPLETE");
        assertThat(problem.getDetail()).doesNotContain(USER_ID.toString());
    }

    @Test
    void anUnavailableIdentityProviderFailsClosedAsServiceUnavailable() {
        ProblemDetail problem = handler.handleProblem(
                new ProblemException(Problem.IDENTITY_PROVIDER_UNAVAILABLE, "PROVIDER_UNREACHABLE")).getBody();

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

    /**
     * The published contract, problem by problem: status, type, title, code and detail exactly as
     * clients receive them. The frontend and other services branch on type and code.
     */
    @ParameterizedTest
    @MethodSource("publishedProblems")
    void everyDomainProblemKeepsItsPublishedResponse(Problem problem, int status, String type, String title,
            String code, String detail) {
        ResponseEntity<ProblemDetail> response = handler.handleProblem(new ProblemException(problem, USER_ID));

        assertThat(response.getStatusCode().value()).isEqualTo(status);
        assertThat(response.getBody().getStatus()).isEqualTo(status);
        assertThat(response.getBody().getType()).hasToString(type);
        assertThat(response.getBody().getTitle()).isEqualTo(title);
        assertThat(response.getBody().getProperties()).containsExactly(Map.entry("code", code));
        assertThat(response.getBody().getDetail()).isEqualTo(detail);
        assertThat(response.getHeaders().getFirst(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(status == 401 ? "Bearer" : null);
    }

    @Test
    void everyDomainProblemHasAPublishedResponse() {
        assertThat(publishedProblems().map(arguments -> arguments.get()[0])).containsExactlyInAnyOrder((Object[]) Problem.values());
    }

    static Stream<Arguments> publishedProblems() {
        return Stream.of(
                Arguments.of(Problem.PASSWORD_POLICY_REJECTED, 400, "urn:crm:problem:validation-failed", "Invalid password", "PASSWORD_POLICY_REJECTED",
                        "The password does not meet the required policy."),
                Arguments.of(Problem.REAUTHENTICATION_REQUIRED, 401, "urn:crm:problem:session-invalid", "Reauthentication required", "REAUTHENTICATION_REQUIRED",
                        "Authenticate again before performing this operation."),
                Arguments.of(Problem.FORBIDDEN, 403, "urn:crm:problem:forbidden", "Forbidden", "FORBIDDEN",
                        "The caller is not permitted to perform this operation."),
                Arguments.of(Problem.USER_NOT_FOUND, 404, "urn:crm:problem:user-not-found", "User not found", "USER_NOT_FOUND",
                        "The user was not found."),
                Arguments.of(Problem.AUDIT_EVENT_NOT_FOUND, 404, "urn:crm:problem:audit-event-not-found", "Audit event not found", "AUDIT_EVENT_NOT_FOUND",
                        "The audit event was not found."),
                Arguments.of(Problem.USER_DELETED, 409, "urn:crm:problem:user-deleted", "User deleted", "USER_DELETED",
                        "The user has been deleted."),
                Arguments.of(Problem.EMAIL_UNAVAILABLE, 409, "urn:crm:problem:email-unavailable", "Email unavailable", "EMAIL_UNAVAILABLE",
                        "The email address cannot be assigned to a new user."),
                Arguments.of(Problem.USER_STATUS_CONFLICT, 409, "urn:crm:problem:user-status-conflict", "User status conflict", "USER_STATUS_CONFLICT",
                        "The user's current status does not allow this operation."),
                Arguments.of(Problem.USER_NOT_PENDING, 409, "urn:crm:problem:user-not-pending", "User not pending", "USER_NOT_PENDING",
                        "The user has no pending invitation."),
                Arguments.of(Problem.ONBOARDING_INCOMPLETE, 409, "urn:crm:problem:onboarding-incomplete", "Onboarding incomplete", "ONBOARDING_INCOMPLETE",
                        "Password setup and authenticator enrolment are not both complete."),
                Arguments.of(Problem.RESET_CODE_INVALID, 409, "urn:crm:problem:conflicting-state", "Reset could not be completed", "RESET_CODE_INVALID",
                        "The reset code could not be accepted."),
                Arguments.of(Problem.VERIFICATION_EXPIRED, 409, "urn:crm:problem:conflicting-state", "Conflicting state", "VERIFICATION_EXPIRED",
                        "The verification could not be accepted."),
                Arguments.of(Problem.VERIFICATION_CODE_INVALID, 409, "urn:crm:problem:conflicting-state", "Conflicting state", "VERIFICATION_CODE_INVALID",
                        "The verification could not be accepted."),
                Arguments.of(Problem.VERIFICATION_ATTEMPTS_EXHAUSTED, 409, "urn:crm:problem:conflicting-state", "Conflicting state", "VERIFICATION_ATTEMPTS_EXHAUSTED",
                        "The verification could not be accepted."),
                Arguments.of(Problem.MFA_RECOVERY_INCOMPLETE, 409, "urn:crm:problem:mfa-recovery-incomplete", "Recovery could not be confirmed", "MFA_RECOVERY_INCOMPLETE",
                        "Recovery could not yet be confirmed. Follow the recovery screen for the next step."),
                Arguments.of(Problem.MFA_RECOVERY_RESET_PENDING, 409, "urn:crm:problem:mfa-recovery-incomplete", "Recovery could not be confirmed", "MFA_RECOVERY_RESET_PENDING",
                        "Recovery could not yet be confirmed. Follow the recovery screen for the next step."),
                Arguments.of(Problem.MFA_RECOVERY_REAUTHENTICATION_REQUIRED, 409, "urn:crm:problem:mfa-recovery-incomplete", "Recovery could not be confirmed", "MFA_RECOVERY_REAUTHENTICATION_REQUIRED",
                        "Recovery could not yet be confirmed. Follow the recovery screen for the next step."),
                Arguments.of(Problem.MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED, 409, "urn:crm:problem:mfa-recovery-incomplete", "Recovery could not be confirmed", "MFA_RECOVERY_AUTHENTICATOR_NOT_VERIFIED",
                        "Recovery could not yet be confirmed. Follow the recovery screen for the next step."),
                Arguments.of(Problem.PROMOTION_CONFLICT, 409, "urn:crm:problem:conflicting-state", "Handover cannot proceed", "PROMOTION_CONFLICT",
                        "Refresh the promotion status. Handover must be ready before completion, and completion cannot race cancellation."),
                Arguments.of(Problem.INELIGIBLE_TRANSFER_TARGET, 409, "urn:crm:problem:ineligible-transfer-target", "Receiving Agent not eligible", "INELIGIBLE_TRANSFER_TARGET",
                        "Choose a different Agent who is active and not the account being promoted."),
                Arguments.of(Problem.AUDIT_EVENT_CONFLICT, 409, "urn:crm:problem:audit-event-conflict", "Audit event conflict", "AUDIT_EVENT_CONFLICT",
                        "A different audit event already uses this event identifier."),
                Arguments.of(Problem.AUDIT_INGESTION_UNAVAILABLE, 503, "urn:crm:problem:audit-store-unavailable", "Audit store unavailable", "AUDIT_STORE_UNAVAILABLE",
                        "The audit event could not be durably accepted."),
                Arguments.of(Problem.AUDIT_READ_UNAVAILABLE, 503, "urn:crm:problem:audit-store-unavailable", "Audit store unavailable", "AUDIT_STORE_UNAVAILABLE",
                        "Audit history is temporarily unavailable. Please try again."),
                Arguments.of(Problem.CLIENT_TRANSITION_UNAVAILABLE, 503, "urn:crm:problem:client-transition-unavailable", "Handover service unavailable", "CLIENT_TRANSITION_UNAVAILABLE",
                        "The handover service could not confirm the transition. Its saved progress is preserved; refresh or retry when available."),
                Arguments.of(Problem.VERIFICATION_SERVICE_UNAVAILABLE, 503, "urn:crm:problem:verification-service-unavailable", "Email verification unavailable", "VERIFICATION_SERVICE_UNAVAILABLE",
                        "Email verification is unavailable. Contact your administrator to check the verification service before retrying."),
                Arguments.of(Problem.IDENTITY_PROVIDER_UNAVAILABLE, 503, "urn:crm:problem:identity-provider-unavailable", "Identity provider unavailable", "IDENTITY_PROVIDER_UNAVAILABLE",
                        "The request could not be verified. Try again."));
    }

    @SuppressWarnings("unused")
    private void headerProbe(String idempotencyKey) {
    }
    @Test
    void verificationSecretFailureIsAServiceOutageWithoutLeakingProviderDetails() {
        ProblemDetail problem = handler.handleProblem(
                new ProblemException(Problem.VERIFICATION_SERVICE_UNAVAILABLE, new RuntimeException("sensitive resource and provider context"))).getBody();
        assertThat(problem.getStatus()).isEqualTo(503);
        assertThat(problem.getProperties()).containsEntry("code", "VERIFICATION_SERVICE_UNAVAILABLE");
        assertThat(problem.getTitle()).isEqualTo("Email verification unavailable");
        assertThat(problem.getDetail()).doesNotContain("sensitive", "resource", "provider context");
    }

}
