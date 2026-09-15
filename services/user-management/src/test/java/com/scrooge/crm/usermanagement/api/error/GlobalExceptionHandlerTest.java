package com.scrooge.crm.usermanagement.api.error;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.usermanagement.domain.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.UserOperation;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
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
    void anUnknownUserIsNotFound() {
        ProblemDetail problem = handler.handleUserNotFound(new UserNotFoundException(USER_ID));

        assertThat(problem.getStatus()).isEqualTo(404);
        assertThat(problem.getProperties()).containsEntry("code", "USER_NOT_FOUND");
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

    @SuppressWarnings("unused")
    private void headerProbe(String idempotencyKey) {
    }
}
