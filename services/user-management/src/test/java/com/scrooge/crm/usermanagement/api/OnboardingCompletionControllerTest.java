package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderUnavailableException;
import com.scrooge.crm.usermanagement.domain.onboarding.OnboardingIncompleteException;
import com.scrooge.crm.usermanagement.domain.onboarding.OnboardingService;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.net.URI;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Transport for onboarding completion: reached through the production filter chain without the
 * current-state check, as the token's own identity, and every refusal mapped without disclosure.
 *
 * <p><b>{@link OnboardingService} is a Mockito mock</b>; its decisions are {@code OnboardingServiceTest}'s.
 */
@WebMvcTest(OnboardingCompletionController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class, OnboardingService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class OnboardingCompletionControllerTest {

    private static final String PATH = "/api/v1/me/onboarding-completions";

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final AuthorizationCheckService checks;
    private final OnboardingService onboarding;
    private SessionIdentity token;

    OnboardingCompletionControllerTest(MockMvcTester mvc, JwtDecoder jwtDecoder, AuthorizationCheckService checks,
            OnboardingService onboarding) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.checks = checks;
        this.onboarding = onboarding;
    }

    @BeforeEach
    void tokenPresented() {
        token = HumanCaller.authenticate(jwtDecoder);
    }

    private MvcTestResult complete(String idempotencyKey) {
        var request = mvc.post().uri(PATH).header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER);
        if (idempotencyKey != null) {
            request = request.header("Idempotency-Key", idempotencyKey);
        }
        return request.exchange();
    }

    @Test
    void aCompletedOnboardingReturnsTheActiveUserWithoutTheEntryCheck() {
        CrmUser user = CrmUser.invite(HumanCaller.USER_ID, "Ada", "Lovelace", "ada@example.test", Role.AGENT,
                HumanCaller.NOW.minusSeconds(7200));
        user.activate(HumanCaller.SESSION.subject(), HumanCaller.NOW);
        when(onboarding.complete(eq(token), eq("key-1"), any(CorrelationId.class))).thenReturn(user);

        MvcTestResult response = complete("key-1");

        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("ACTIVE");
        assertThat(response).bodyText().doesNotContain(HumanCaller.SESSION.subject());
        verifyNoInteractions(checks);
    }

    @Test
    void incompleteSetupConflictsAndAProviderOutageIsUnavailable() {
        when(onboarding.complete(any(), eq("incomplete"), any())).thenThrow(new OnboardingIncompleteException(HumanCaller.USER_ID));
        when(onboarding.complete(any(), eq("outage"), any()))
                .thenThrow(new IdentityProviderUnavailableException("PROVIDER_UNREACHABLE"));

        assertThat(complete("incomplete")).hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("ONBOARDING_INCOMPLETE");
        assertThat(complete("outage")).hasStatus(503).bodyJson().extractingPath("$.code").isEqualTo("IDENTITY_PROVIDER_UNAVAILABLE");
    }

    @Test
    void anUnboundTokenIsForbiddenAndAnEndedSessionMustSignInAgain() {
        when(onboarding.complete(any(), eq("unbound"), any())).thenThrow(new ActorAuthorizationException(DenialReason.ACCOUNT_UNKNOWN));
        when(onboarding.complete(any(), eq("ended"), any())).thenThrow(new ActorAuthorizationException(DenialReason.SESSION_TERMINATED));

        assertThat(complete("unbound")).hasStatus(403);
        assertThat(complete("ended")).hasStatus(401);
    }

    @Test
    void aCompletionWithoutAValidIdempotencyKeyIsABadRequest() {
        assertThat(complete(null)).as("missing").hasStatus(400);
        assertThat(complete(" ")).as("blank").hasStatus(400);
        assertThat(complete("k".repeat(129))).as("overlong").hasStatus(400);
        verifyNoInteractions(onboarding);
    }

    @Test
    void anEncodedPathThatReachesTheControllerAsAnActorIsServedWithThatActorsOwnToken() {
        HumanCaller.signIn(jwtDecoder, checks, Role.AGENT);
        CrmUser user = CrmUser.invite(HumanCaller.USER_ID, "Ada", "Lovelace", "ada@example.test", Role.AGENT,
                HumanCaller.NOW.minusSeconds(7200));
        user.activate(HumanCaller.SESSION.subject(), HumanCaller.NOW);
        when(onboarding.complete(eq(HumanCaller.SESSION), eq("key-1"), any(CorrelationId.class))).thenReturn(user);

        // The firewall admits %2D and Spring MVC decodes it to this route, but the filter's exact match does
        // not, so the ordinary check runs and the controller receives an Actor rather than the raw token.
        assertThat(mvc.post().uri(URI.create("/api/v1/me/onboarding%2Dcompletions"))
                        .header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                        .header("Idempotency-Key", "key-1"))
                .hasStatusOk();
        verify(checks).check(any(), any(), any());
    }

    @Test
    void anUnauthenticatedCompletionNeverReachesTheService() {
        assertThat(mvc.post().uri(PATH).header("Idempotency-Key", "key-1")).hasStatus(401);
        verifyNoInteractions(onboarding);
    }
}
