package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller boundary: which kind of token reaches which surface, and as what principal.
 *
 * <p>Requests carry real {@code Authorization: Bearer} headers and pass through the production
 * filter chain and {@code CognitoAuthenticationConverter}. Only decoding is stubbed - the
 * {@link JwtDecoder} mock returns a prepared token for each bearer value - so this proves the
 * access rules and principal mapping, not signature or claim validation, which
 * {@code CognitoAccessTokenValidatorTest} covers against really signed tokens.
 *
 * <p>Client IDs match {@code crm.service-auth} in the test resources.
 */
// The probe is imported explicitly: Spring Boot's test type-exclude filter keeps classes nested
// inside a test class out of component scanning, so listing it in controllers alone registers nothing.
@WebMvcTest(AuthorizationCheckController.class)
@Import({SecurityConfig.class, SecurityConfigTest.TestClock.class, SecurityConfigTest.ProbeController.class})
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class SecurityConfigTest {

    private static final Instant NOW = Instant.parse("2026-09-13T09:00:00Z");
    private static final Instant AUTH_TIME = Instant.parse("2026-09-13T08:00:00Z");
    private static final String HUMAN_CLIENT = "test-human-client";
    private static final String CLIENT_SERVICE_CLIENT = "test-client-service";
    private static final String INTERNAL_SCOPE = "user-management/authorization.check";
    private static final String AUDIT_WRITE_SCOPE = "user-management/audit-events.write";
    private static final String AUDIT_READ_SCOPE = "user-management/audit-events.read";
    /** The read route Client Management actually calls, as declared in the contract. */
    private static final String CLIENT_AUDIT_READ = "/internal/v1/clients/" + UUID.randomUUID() + "/audit-events";
    private static final UUID USER_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @TestConfiguration
    static class TestClock {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    /** Test-only endpoints on each surface that echo the principal the chain produced. */
    @RestController
    static class ProbeController {

        @GetMapping("/api/v1/security-probe")
        String humanProbe(@AuthenticationPrincipal Actor caller) {
            return caller.session().subject() + ":" + caller.role();
        }

        @PostMapping("/internal/v1/security-probe")
        String serviceProbe(@AuthenticationPrincipal CallingService caller, @RequestBody String ignoredBody) {
            return caller.name();
        }

        @PostMapping("/internal/v1/audit-events")
        String auditWriteProbe(@AuthenticationPrincipal CallingService caller, @RequestBody String ignoredBody) {
            return caller.name();
        }

        @GetMapping("/internal/v1/clients/{clientId}/audit-events")
        String auditReadProbe(@AuthenticationPrincipal CallingService caller) {
            return caller.name();
        }

        @GetMapping("/outside-the-declared-surfaces")
        String outside() {
            return "reached";
        }

        @PostMapping("/api/v1/me/onboarding-completions")
        String onboardingProbe(@AuthenticationPrincipal SessionIdentity caller) {
            return "pending:" + caller.subject();
        }

        @PostMapping("/api/v1/me/logout")
        String logoutProbe(@AuthenticationPrincipal SessionIdentity caller) {
            return "logout:" + caller.subject();
        }

        @PostMapping("/api/v1/me/session/page-hidden")
        String pageHiddenProbe(@AuthenticationPrincipal SessionIdentity caller) {
            return "page-hidden:" + caller.subject();
        }

        @PostMapping("/api/v1/me/credential-transition-completions")
        String credentialTransitionCompletionProbe(@AuthenticationPrincipal SessionIdentity caller) {
            return "recovery:" + caller.subject();
        }

        @GetMapping("/api/v1/me/mfa-recovery-status")
        String mfaRecoveryStatusProbe(@AuthenticationPrincipal SessionIdentity caller) {
            return "status:" + caller.subject();
        }

        @PostMapping("/api/v1/me/mfa-recovery-completions")
        String mfaRecoveryCompletionProbe(@AuthenticationPrincipal SessionIdentity caller) {
            return "mfa-recovery:" + caller.subject();
        }

        @PostMapping("/api/v1/password-reset-requests")
        String passwordResetRequestProbe() {
            return "reset-request";
        }

        @PostMapping("/api/v1/password-reset-completions")
        String passwordResetCompletionProbe() {
            return "reset-completion";
        }

        @PostMapping("/api/v1/users/{userId}/email-change-requests/{requestId}/verifications")
        String emailChangeVerificationProbe(@AuthenticationPrincipal SessionIdentity caller) {
            return "verify:" + caller.subject();
        }
    }

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final AuthorizationCheckService authorizationChecks;

    SecurityConfigTest(MockMvcTester mvc, JwtDecoder jwtDecoder, AuthorizationCheckService authorizationChecks) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.authorizationChecks = authorizationChecks;
    }

    private static Jwt.Builder accessToken(String clientId) {
        return Jwt.withTokenValue("decoded")
                .header("alg", "RS256")
                .issuedAt(NOW)
                .expiresAt(NOW.plusSeconds(3600))
                .claim("token_use", "access")
                .claim("client_id", clientId);
    }

    private static Jwt humanToken(String scope) {
        return accessToken(HUMAN_CLIENT)
                .subject("user-sub-1")
                .claim("origin_jti", "family-1")
                .claim("auth_time", AUTH_TIME.getEpochSecond())
                .claim("scope", scope)
                .build();
    }

    private static Jwt serviceToken(String scope) {
        return accessToken(CLIENT_SERVICE_CLIENT).subject(CLIENT_SERVICE_CLIENT).claim("scope", scope).build();
    }

    @BeforeEach
    void preparedTokens() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.granted(USER_ID, Role.ADMIN, AccountStatus.ACTIVE));
        when(jwtDecoder.decode("human-token")).thenReturn(humanToken("openid email"));
        when(jwtDecoder.decode("human-token-claiming-internal-scope")).thenReturn(humanToken("openid " + INTERNAL_SCOPE));
        when(jwtDecoder.decode("service-token")).thenReturn(serviceToken(INTERNAL_SCOPE));
        when(jwtDecoder.decode("audit-writer-token")).thenReturn(serviceToken(AUDIT_WRITE_SCOPE));
        when(jwtDecoder.decode("audit-reader-token")).thenReturn(serviceToken(AUDIT_READ_SCOPE));
        when(jwtDecoder.decode("human-audit-writer-token")).thenReturn(humanToken(AUDIT_WRITE_SCOPE));
        when(jwtDecoder.decode("unscoped-service-token")).thenReturn(serviceToken("some-other/scope"));
        when(jwtDecoder.decode("rejected-token")).thenThrow(new BadJwtException("Jwt expired at 2026-09-13T08:00:00Z"));
    }

    private static String bearer(String token) {
        return "Bearer " + token;
    }

    @Test
    void aRequestWithoutATokenIsUnauthorizedWithAProblemBody() {
        assertThat(mvc.get().uri("/api/v1/security-probe"))
                .hasStatus(401)
                .hasHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo(401);
    }

    @Test
    void aRejectedTokenIsUnauthorizedWithoutSayingWhyOrEchoingIt() {
        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("rejected-token")))
                .hasStatus(401)
                .bodyText()
                .doesNotContain("rejected-token")
                .doesNotContain("expired");
    }

    @Test
    void aHumanTokenReachesUserApisAsTheActorTheCurrentStateCheckReturned() {
        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatusOk()
                .bodyText()
                .isEqualTo("user-sub-1:ADMIN");

        verify(authorizationChecks).check(
                eq(new SessionIdentity("user-sub-1", "family-1", AUTH_TIME)), any(SessionActivity.class), any());
    }

    @Test
    void logoutReachesItsHandlerAsTheTokenIdentityWithoutTheNormalStateCheck() {
        assertThat(mvc.post().uri("/api/v1/me/logout").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatusOk().bodyText().isEqualTo("logout:user-sub-1");

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void thePageHiddenReportReachesItsHandlerAsTheTokenIdentityWithoutTheStateCheck() {
        // The check would establish or extend the session, and would clear the very mark this sets.
        assertThat(mvc.post().uri("/api/v1/me/session/page-hidden").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatusOk().bodyText().isEqualTo("page-hidden:user-sub-1");
        assertThat(mvc.post().uri("/api/v1/me/session/page-hidden")).hasStatus(401);
        assertThat(mvc.post().uri("/api/v1/me/session/page-hidden").header(HttpHeaders.AUTHORIZATION, bearer("service-token")))
                .hasStatus(403);

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void thePageHiddenExemptionMatchesOnlyTheExactMethodAndPath() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThat(mvc.get().uri("/api/v1/me/session/page-hidden").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri("/api/v1/me/session/page-hidden/").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri("/api/v1/me/session").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);

        verify(authorizationChecks, times(3)).check(any(), any(), any());
    }

    @Test
    void theLogoutExemptionMatchesOnlyTheExactMethodAndPath() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThat(mvc.get().uri("/api/v1/me/logout").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.put().uri("/api/v1/me/logout").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri("/api/v1/me/logout/").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri("/api/v1/me/logout/extra").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri("/api/v1/me/Logout").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);

        verify(authorizationChecks, times(5)).check(any(), any(), any());
    }

    @Test
    void onlyTheUserInitiatedHeaderMakesAUserApiRequestCountAsActivity() {
        mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("human-token"))
                .header("X-CRM-User-Initiated", "true").exchange();
        verify(authorizationChecks).check(any(), eq(new SessionActivity(true, true)), any());

        mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("human-token"))
                .header("X-CRM-User-Initiated", "yes").exchange();
        mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("human-token")).exchange();
        verify(authorizationChecks, times(2)).check(any(), eq(new SessionActivity(true, false)), any());
    }

    @Test
    void aUserWhoseSessionIsNoLongerValidMustSignInAgain() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.SESSION_EXPIRED_INACTIVITY));

        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(401)
                .hasHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .bodyText()
                .doesNotContain("EXPIRED");
    }

    @Test
    void aUserWhoseAccountIsNotActiveIsForbidden() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403)
                .bodyText()
                .doesNotContain("ACCOUNT");
    }

    @Test
    void aCurrentStateCheckThatCannotCompleteFailsClosed() {
        when(authorizationChecks.check(any(), any(), any())).thenThrow(new IllegalStateException("database unavailable"));

        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(503)
                .bodyText()
                .doesNotContain("database");
    }

    @Test
    void theBareApiPathIsCheckedLikeEveryPathBeneathIt() {
        // A session refusal is 401. The chain's default denial for an unmatched path is 403, so a
        // 401 here can only have come from the current-state check.
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.SESSION_EXPIRED_INACTIVITY));

        assertThat(mvc.get().uri("/api").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(401);

        verify(authorizationChecks).check(
                eq(new SessionIdentity("user-sub-1", "family-1", AUTH_TIME)), any(SessionActivity.class), any());
    }

    @Test
    void aPathThatMerelyStartsWithApiIsNotTreatedAsTheUserApi() {
        assertThat(mvc.get().uri("/apiary").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void machineCallersAndInternalRoutesNeverTriggerTheUserCurrentStateCheck() {
        mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("service-token")).exchange();
        mvc.post().uri("/internal/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("service-token"))
                .contentType(MediaType.APPLICATION_JSON).content("{}").exchange();

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void aServiceTokenIsForbiddenOnUserApis() {
        assertThat(mvc.get().uri("/api/v1/security-probe").header(HttpHeaders.AUTHORIZATION, bearer("service-token")))
                .hasStatus(403)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void aServiceTokenWithTheScopeReachesInternalApisAsTheServiceItsClientBelongsTo() {
        // The body claims to be another service. The identity comes from client_id, never the body.
        assertThat(mvc.post()
                        .uri("/internal/v1/security-probe")
                        .header(HttpHeaders.AUTHORIZATION, bearer("service-token"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"callingService\":\"TRANSACTION_SERVICE\",\"clientId\":\"test-transaction-service\"}"))
                .hasStatusOk()
                .bodyText()
                .isEqualTo("CLIENT_SERVICE");
    }

    @Test
    void aServiceTokenWithoutTheScopeIsForbiddenOnInternalApis() {
        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .header(HttpHeaders.AUTHORIZATION, bearer("unscoped-service-token"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .hasStatus(403);

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void auditRoutesRequireTheirSpecificMachineScopes() {
        assertThat(mvc.post().uri("/internal/v1/audit-events")
                        .header(HttpHeaders.AUTHORIZATION, bearer("audit-writer-token"))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .hasStatusOk().bodyText().isEqualTo("CLIENT_SERVICE");
        assertThat(mvc.get().uri(CLIENT_AUDIT_READ)
                        .header(HttpHeaders.AUTHORIZATION, bearer("audit-reader-token")))
                .hasStatusOk().bodyText().isEqualTo("CLIENT_SERVICE");

        assertThat(mvc.post().uri("/internal/v1/audit-events")
                        .header(HttpHeaders.AUTHORIZATION, bearer("service-token"))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .hasStatus(403);
        assertThat(mvc.get().uri(CLIENT_AUDIT_READ)
                        .header(HttpHeaders.AUTHORIZATION, bearer("audit-writer-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri("/internal/v1/audit-events")
                        .header(HttpHeaders.AUTHORIZATION, bearer("human-audit-writer-token"))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .hasStatus(403);
    }

    @Test
    void aHumanTokenIsForbiddenOnInternalApisEvenIfItCarriesTheInternalScope() {
        assertThat(mvc.post()
                        .uri("/internal/v1/authorization-checks")
                        .header(HttpHeaders.AUTHORIZATION, bearer("human-token-claiming-internal-scope"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"subject":"user-sub-1","originJti":"family-1","authTime":"2026-09-13T08:00:00Z","activityEligible":true,"userInitiated":true}
                                """))
                .hasStatus(403);

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void aPathOutsideTheDeclaredSurfacesIsDeniedEvenToAValidCaller() {
        assertThat(mvc.get().uri("/outside-the-declared-surfaces").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
    }

    private static final String ONBOARDING_PATH = "/api/v1/me/onboarding-completions";
    private static final String CREDENTIAL_TRANSITION_COMPLETION_PATH = "/api/v1/me/credential-transition-completions";
    private static final String MFA_RECOVERY_STATUS_PATH = "/api/v1/me/mfa-recovery-status";
    private static final String MFA_RECOVERY_COMPLETION_PATH = "/api/v1/me/mfa-recovery-completions";
    private static final String PASSWORD_RESET_REQUEST_PATH = "/api/v1/password-reset-requests";
    private static final String PASSWORD_RESET_COMPLETION_PATH = "/api/v1/password-reset-completions";
    private static final String EMAIL_CHANGE_VERIFICATION_PATH = "/api/v1/users/" + USER_ID
            + "/email-change-requests/" + USER_ID + "/verifications";

    private record ApiOperation(HttpMethod method, String path) {
    }

    /**
     * Every /api operation the published contract declares, path parameters filled with a UUID. Read
     * from the file, like {@code InternalScopeContractTest}, so an operation added to the contract is
     * covered here without anyone remembering to list it.
     */
    private static List<ApiOperation> contractApiOperations() throws IOException {
        Pattern pathLine = Pattern.compile("^  (/\\S+):\\s*$");
        Pattern methodLine = Pattern.compile("^    (get|post|put|patch|delete):\\s*$");
        List<ApiOperation> operations = new ArrayList<>();
        String path = null;
        for (String line : Files.readAllLines(Path.of("openapi/user-management-v1.yaml"))) {
            Matcher pathMatch = pathLine.matcher(line);
            if (pathMatch.matches()) {
                path = pathMatch.group(1);
                continue;
            }
            Matcher methodMatch = methodLine.matcher(line);
            if (methodMatch.matches() && path != null && path.startsWith("/api/")) {
                operations.add(new ApiOperation(HttpMethod.valueOf(methodMatch.group(1).toUpperCase(Locale.ROOT)),
                        path.replaceAll("\\{[^}]+}", USER_ID.toString())));
            }
        }
        return operations;
    }

    @Test
    void onboardingCompletionSkipsTheCurrentStateCheck() {
        assertThat(mvc.post().uri(ONBOARDING_PATH).header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatusOk()
                .bodyText()
                .isEqualTo("pending:user-sub-1");

        verify(authorizationChecks, never()).check(any(), any(), any());
    }

    @Test
    void theOnboardingExemptionMatchesOnlyTheExactMethodAndPath() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThat(mvc.get().uri(ONBOARDING_PATH).header(HttpHeaders.AUTHORIZATION, bearer("human-token"))).hasStatus(403);
        assertThat(mvc.put().uri(ONBOARDING_PATH).header(HttpHeaders.AUTHORIZATION, bearer("human-token"))).hasStatus(403);
        assertThat(mvc.post().uri(ONBOARDING_PATH + "/").header(HttpHeaders.AUTHORIZATION, bearer("human-token"))).hasStatus(403);
        assertThat(mvc.post().uri(ONBOARDING_PATH + "/extra").header(HttpHeaders.AUTHORIZATION, bearer("human-token"))).hasStatus(403);
        assertThat(mvc.post().uri("/api/v1/me/Onboarding-Completions").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);

        verify(authorizationChecks, times(5)).check(any(), any(), any());
    }

    @Test
    void onboardingCompletionStillRequiresACrmUserToken() {
        assertThat(mvc.post().uri(ONBOARDING_PATH)).hasStatus(401);
        assertThat(mvc.post().uri(ONBOARDING_PATH).header(HttpHeaders.AUTHORIZATION, bearer("service-token"))).hasStatus(403);
    }

    @Test
    void credentialTransitionCompletionExemptionMatchesOnlyTheExactMethodAndPath() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThat(mvc.post().uri(CREDENTIAL_TRANSITION_COMPLETION_PATH)
                        .header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatusOk().bodyText().isEqualTo("recovery:user-sub-1");
        assertThat(mvc.get().uri(CREDENTIAL_TRANSITION_COMPLETION_PATH)
                        .header(HttpHeaders.AUTHORIZATION, bearer("human-token"))).hasStatus(403);
        assertThat(mvc.post().uri(CREDENTIAL_TRANSITION_COMPLETION_PATH + "/")
                        .header(HttpHeaders.AUTHORIZATION, bearer("human-token"))).hasStatus(403);
        assertThat(mvc.post().uri(CREDENTIAL_TRANSITION_COMPLETION_PATH + "/extra")
                        .header(HttpHeaders.AUTHORIZATION, bearer("human-token"))).hasStatus(403);
        verify(authorizationChecks, times(3)).check(any(), any(), any());
    }

    @Test
    void publicPasswordResetExemptionsMatchOnlyTheirExactPostPaths() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThat(mvc.post().uri(PASSWORD_RESET_REQUEST_PATH)).hasStatusOk().bodyText().isEqualTo("reset-request");
        assertThat(mvc.post().uri(PASSWORD_RESET_COMPLETION_PATH)).hasStatusOk().bodyText().isEqualTo("reset-completion");
        assertThat(mvc.get().uri(PASSWORD_RESET_REQUEST_PATH).header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri(PASSWORD_RESET_REQUEST_PATH + "/").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        verify(authorizationChecks, times(2)).check(any(), any(), any());
    }

    @Test
    void emailChangeVerificationExemptionMatchesOnlyTheExactMethodAndPath() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));

        assertThat(mvc.post().uri(EMAIL_CHANGE_VERIFICATION_PATH).header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatusOk().bodyText().isEqualTo("verify:user-sub-1");
        assertThat(mvc.get().uri(EMAIL_CHANGE_VERIFICATION_PATH).header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri(EMAIL_CHANGE_VERIFICATION_PATH + "/").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri(EMAIL_CHANGE_VERIFICATION_PATH + "/extra").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri(EMAIL_CHANGE_VERIFICATION_PATH.replace("verifications", "Verifications"))
                        .header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        verify(authorizationChecks, times(4)).check(any(), any(), any());
    }

    @Test
    void aPendingUserIsRefusedOnEveryContractOperationExceptItsNarrowExemptionsBeforeAnyHandlerRuns() throws IOException {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));
        List<ApiOperation> others = contractApiOperations().stream()
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.POST, ONBOARDING_PATH)))
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.POST, "/api/v1/me/logout")))
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.POST, "/api/v1/me/session/page-hidden")))
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.POST, CREDENTIAL_TRANSITION_COMPLETION_PATH)))
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.POST, MFA_RECOVERY_COMPLETION_PATH)))
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.GET, MFA_RECOVERY_STATUS_PATH)))
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.POST, EMAIL_CHANGE_VERIFICATION_PATH)))
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.POST, PASSWORD_RESET_REQUEST_PATH)))
                .filter(operation -> !operation.equals(new ApiOperation(HttpMethod.POST, PASSWORD_RESET_COMPLETION_PATH)))
                .toList();
        assertThat(others).hasSize(24).contains(new ApiOperation(HttpMethod.POST, "/api/v1/users"),
                new ApiOperation(HttpMethod.POST, "/api/v1/users/33333333-3333-3333-3333-333333333333/demotions"));

        for (ApiOperation operation : others) {
            assertThat(mvc.method(operation.method()).uri(operation.path())
                            .header(HttpHeaders.AUTHORIZATION, bearer("human-token"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .as(operation.toString())
                    .hasStatus(403);
        }
        // Each 403 came from the check, not from routing: no handler here serves these paths.
        verify(authorizationChecks, times(others.size())).check(any(), any(), any());
    }
    @Test
    void recoveryStatusIsTokenBoundAndOnlyTheExactGetPathSkipsTheCurrentStateCheck() {
        when(authorizationChecks.check(any(), any(), any()))
                .thenReturn(AuthorizationDecision.denied(DenialReason.ACCOUNT_NOT_ACTIVE));
        assertThat(mvc.get().uri(MFA_RECOVERY_STATUS_PATH).header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatusOk().bodyText().isEqualTo("status:user-sub-1");
        assertThat(mvc.get().uri(MFA_RECOVERY_STATUS_PATH)).hasStatus(401);
        assertThat(mvc.get().uri(MFA_RECOVERY_STATUS_PATH).header(HttpHeaders.AUTHORIZATION, bearer("service-token")))
                .hasStatus(403);
        assertThat(mvc.post().uri(MFA_RECOVERY_STATUS_PATH).header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.get().uri(MFA_RECOVERY_STATUS_PATH + "/").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        assertThat(mvc.get().uri(MFA_RECOVERY_STATUS_PATH + "/extra").header(HttpHeaders.AUTHORIZATION, bearer("human-token")))
                .hasStatus(403);
        verify(authorizationChecks, times(3)).check(any(), any(), any());
    }

}
