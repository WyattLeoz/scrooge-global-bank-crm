package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequest;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequestService;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeVerificationService;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** HTTP binding and validation only; the email-change services own policy and state transitions. */
@WebMvcTest(EmailChangeController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class, EmailChangeRequestService.class,
        EmailChangeVerificationService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class EmailChangeControllerTest {

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final AuthorizationCheckService checks;
    private final EmailChangeRequestService requests;
    private final EmailChangeVerificationService verifications;
    private Actor admin;

    EmailChangeControllerTest(MockMvcTester mvc, JwtDecoder jwtDecoder, AuthorizationCheckService checks,
            EmailChangeRequestService requests, EmailChangeVerificationService verifications) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.checks = checks;
        this.requests = requests;
        this.verifications = verifications;
    }

    @BeforeEach
    void signIn() {
        admin = HumanCaller.signIn(jwtDecoder, checks, Role.ADMIN);
    }

    @Test
    void anInitiationBindsTheActorTargetEmailAndIdempotencyKey() {
        UUID targetId = UUID.randomUUID();
        EmailChangeRequest response = pending(targetId);
        when(requests.request(eq(admin), eq(targetId), eq("new@bank.com"), eq("key-1"), any())).thenReturn(response);

        assertThat(mvc.post().uri("/api/v1/users/" + targetId + "/email-change-requests")
                .header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                .header("Idempotency-Key", "key-1")
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"new@bank.com\"}"))
                .hasStatus(202).bodyJson().extractingPath("$.requestId").isEqualTo(response.id().toString());
        verify(requests).request(eq(admin), eq(targetId), eq("new@bank.com"), eq("key-1"), any());
    }

    @Test
    void anInitiationWithoutAUsableInputDoesNotReachTheService() {
        UUID targetId = UUID.randomUUID();

        assertThat(mvc.post().uri("/api/v1/users/" + targetId + "/email-change-requests")
                .header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER).header("Idempotency-Key", "key-1")
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"not-an-email\"}"))
                .hasStatus(400);
        verifyNoInteractions(requests);
    }

    @Test
    void verificationUsesTheTargetTokensSessionWithoutAnIdempotencyHeader() {
        UUID targetId = UUID.randomUUID();
        UUID requestId = UUID.randomUUID();
        SessionIdentity identity = HumanCaller.authenticate(jwtDecoder);
        EmailChangeRequest response = pending(targetId);
        when(verifications.verify(identity, targetId, requestId, "12345678")).thenReturn(response);

        assertThat(mvc.post().uri("/api/v1/users/" + targetId + "/email-change-requests/" + requestId + "/verifications")
                .header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"12345678\"}"))
                .hasStatus(202).bodyJson().extractingPath("$.status").isEqualTo("PENDING");
        verify(verifications).verify(identity, targetId, requestId, "12345678");
    }

    private static EmailChangeRequest pending(UUID userId) {
        Instant now = Instant.parse("2026-09-15T12:00:00Z");
        return EmailChangeRequest.pending(userId, UUID.randomUUID(), "new@bank.com", new byte[] {1}, now.plusSeconds(1800), now);
    }
    @Test
    void unavailableVerificationSecretReturnsAnActionableServiceError() {
        UUID targetId = UUID.randomUUID();
        when(requests.request(eq(admin), eq(targetId), eq("new@bank.com"), eq("key-1"), any()))
                .thenThrow(new ProblemException(Problem.VERIFICATION_SERVICE_UNAVAILABLE));
        assertThat(mvc.post().uri("/api/v1/users/" + targetId + "/email-change-requests")
                .header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER).header("Idempotency-Key", "key-1")
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"new@bank.com\"}"))
                .hasStatus(503).bodyJson().extractingPath("$.code").isEqualTo("VERIFICATION_SERVICE_UNAVAILABLE");
    }

}
