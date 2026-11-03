package com.scrooge.crm.clientrequest.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerProperties;
import com.sun.net.httpserver.HttpExchange;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** Against a stub User Management and Cognito token endpoint on a real local socket. */
class UserManagementAuthorizationClientTest {
    private static final UUID USER = UUID.fromString("3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f");
    private static final Instant SIGNED_IN = Instant.parse("2026-11-02T08:00:00Z");
    private static final Jwt STAFF = Jwt.withTokenValue("staff-bearer").header("alg", "RS256").subject("staff-sub")
        .claim("origin_jti", "family-1").claim("auth_time", SIGNED_IN.getEpochSecond()).build();

    private HttpServer server;
    private UserManagementAuthorizationClient client;
    private volatile int tokenStatus = 200;
    private volatile int checkStatus = 200;
    private volatile long checkDelayMillis;
    private volatile String decision;
    private final AtomicInteger tokenRequests = new AtomicInteger();
    private final List<String> tokenAuthorizations = new CopyOnWriteArrayList<>();
    private final List<String> checkAuthorizations = new CopyOnWriteArrayList<>();
    private final List<String> checkBodies = new CopyOnWriteArrayList<>();

    @BeforeEach void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oauth2/token", exchange -> {
            tokenRequests.incrementAndGet();
            tokenAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            exchange.getRequestBody().readAllBytes();
            respond(exchange, tokenStatus, tokenStatus == 200
                ? "{\"access_token\":\"machine-token\",\"token_type\":\"Bearer\",\"expires_in\":3600}" : "{\"error\":\"server_error\"}");
        });
        server.createContext("/internal/v1/authorization-checks", exchange -> {
            checkAuthorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            checkBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            if (checkDelayMillis > 0) {
                try { Thread.sleep(checkDelayMillis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            }
            respond(exchange, checkStatus, checkStatus == 200 ? decision : "{}");
        });
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        client = new UserManagementAuthorizationClient(base + "/", "case-client", "case-secret", base + "/oauth2/token",
            "user-management/authorization.check", Duration.ofMillis(500), CircuitBreaker.ofDefaults("user-management"));
    }

    @AfterEach void stop() { server.stop(0); SecurityContextHolder.clearContext(); }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String granted(String role, String status) {
        return "{\"granted\":true,\"userId\":\"" + USER + "\",\"role\":\"" + role + "\",\"accountStatus\":\"" + status
            + "\",\"denialReason\":null,\"checkedAt\":\"2026-11-02T09:00:00Z\"}";
    }

    private static String denied(String reason) {
        return "{\"granted\":false,\"userId\":null,\"role\":null,\"accountStatus\":null,\"denialReason\":\"" + reason
            + "\",\"checkedAt\":\"2026-11-02T09:00:00Z\"}";
    }

    private static int deniedStatus(Throwable thrown) {
        assertThat(thrown).isInstanceOf(UserManagementAuthorizationClient.StaffAccessDenied.class);
        return ((UserManagementAuthorizationClient.StaffAccessDenied) thrown).status;
    }

    @Test void anActiveAgentOrAdministratorIsAllowedWithTheirUserId() {
        decision = granted("AGENT", "ACTIVE");
        assertThat(client.check(STAFF, true)).isEqualTo(new UserManagementAuthorizationClient.Staff("AGENT", USER));
        decision = granted("ROOT_ADMIN", "ACTIVE");
        assertThat(client.check(STAFF, false).role()).isEqualTo("ROOT_ADMIN");
    }

    @Test void theCheckCarriesTheMachineTokenAndTheSessionNeverTheStaffBearer() {
        decision = granted("AGENT", "ACTIVE");
        client.check(STAFF, true);
        client.check(STAFF, false);
        assertThat(checkAuthorizations).containsOnly("Bearer machine-token");
        assertThat(String.join("", checkBodies)).doesNotContain("staff-bearer");
        assertThat(checkBodies.get(0)).contains("\"subject\":\"staff-sub\"", "\"originJti\":\"family-1\"",
            "\"authTime\":\"2026-11-02T08:00:00Z\"", "\"activityEligible\":true", "\"userInitiated\":true");
        assertThat(checkBodies.get(1)).contains("\"userInitiated\":false");
        assertThat(tokenAuthorizations).singleElement().asString().startsWith("Basic ");
        assertThat(tokenRequests).as("the machine token is reused until it expires").hasValue(1);
    }

    @Test void aDeniedCheckOrDisabledAccountIs403() {
        decision = denied("ACCOUNT_NOT_ACTIVE");
        assertThat(deniedStatus(catchThrowable(() -> client.check(STAFF, false)))).isEqualTo(403);
        decision = granted("ADMIN", "DISABLED");
        assertThat(deniedStatus(catchThrowable(() -> client.check(STAFF, false)))).isEqualTo(403);
        decision = granted("CLIENT", "ACTIVE");
        assertThat(deniedStatus(catchThrowable(() -> client.check(STAFF, false)))).isEqualTo(403);
    }

    @Test void anEndedSessionIs401() {
        decision = denied("SESSION_EXPIRED_INACTIVITY");
        assertThat(deniedStatus(catchThrowable(() -> client.check(STAFF, false)))).isEqualTo(401);
    }

    @Test void userManagementFailingOrRefusingTheMachineTokenIsNeverADenial() {
        for (int status : new int[] {500, 401, 403}) {
            checkStatus = status;
            assertThat(catchThrowable(() -> client.check(STAFF, false))).as("status " + status)
                .isInstanceOf(RuntimeException.class)
                .isNotInstanceOf(UserManagementAuthorizationClient.StaffAccessDenied.class);
        }
    }

    @Test void aSlowUserManagementTimesOutAsUnavailable() {
        decision = granted("AGENT", "ACTIVE");
        checkDelayMillis = 1500;
        assertThat(catchThrowable(() -> client.check(STAFF, false)))
            .isInstanceOf(RuntimeException.class)
            .isNotInstanceOf(UserManagementAuthorizationClient.StaffAccessDenied.class);
    }

    @Test void theTokenEndpointDownIsUnavailableAndUserManagementIsNotCalled() {
        tokenStatus = 500;
        assertThat(catchThrowable(() -> client.check(STAFF, false)))
            .isInstanceOf(RuntimeException.class)
            .isNotInstanceOf(UserManagementAuthorizationClient.StaffAccessDenied.class);
        assertThat(checkAuthorizations).isEmpty();
    }

    @Test void missingMachineCredentialsStopADeployedServiceAndFailEachLocalCheck() {
        var unconfigured = new UserManagementAuthorizationClient("http://users.test", "", "", "", "scope", Duration.ofSeconds(1),
            CircuitBreaker.ofDefaults("user-management"));
        assertThatIllegalStateException().isThrownBy(unconfigured::requireConfigured);
        assertThatThrownBy(() -> unconfigured.check(STAFF, false)).isInstanceOf(IllegalStateException.class);
        client.requireConfigured();
    }

    @Test void repeatedFailuresOpenTheBreakerAndTheNextCheckIsRefusedWithoutCallingUserManagement() {
        UserManagementAuthorizationClient guarded = clientWithBreaker(4);
        checkStatus = 500;
        for (int i = 0; i < 4; i++) {
            assertThat(catchThrowable(() -> guarded.check(STAFF, false))).isNotInstanceOf(CallNotPermittedException.class);
        }
        int sent = checkAuthorizations.size();
        assertThat(catchThrowable(() -> guarded.check(STAFF, false))).isInstanceOf(CallNotPermittedException.class)
            .isNotInstanceOf(UserManagementAuthorizationClient.StaffAccessDenied.class);
        assertThat(checkAuthorizations).as("an open breaker sends nothing").hasSize(sent);
    }

    @Test void anOpenBreakerIs503AtTheGuardNeverAllowed() throws Exception {
        UserManagementAuthorizationClient guarded = clientWithBreaker(4);
        decision = granted("AGENT", "ACTIVE");
        checkStatus = 500;
        for (int i = 0; i < 4; i++) catchThrowable(() -> guarded.check(STAFF, false));
        checkStatus = 200; // User Management is back, but the breaker stays open for its wait.
        int sent = checkAuthorizations.size();

        @SuppressWarnings("unchecked")
        var guard = new StaffReadGuard(guarded, org.mockito.Mockito.mock(ObjectProvider.class));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(STAFF));
        var response = new MockHttpServletResponse();
        boolean[] passed = {false};
        guard.filter().doFilter(new MockHttpServletRequest("GET", "/api/v1/cases"), response, (req, res) -> passed[0] = true);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(passed[0]).as("the request never reaches the controller").isFalse();
        assertThat(checkAuthorizations).hasSize(sent);
    }

    @Test void aDenialIsAnAnswerAndDoesNotOpenTheBreaker() {
        UserManagementAuthorizationClient guarded = clientWithBreaker(4);
        decision = denied("ACCOUNT_NOT_ACTIVE");
        for (int i = 0; i < 6; i++) {
            assertThat(deniedStatus(catchThrowable(() -> guarded.check(STAFF, false)))).isEqualTo(403);
        }
        assertThat(checkAuthorizations).hasSize(6);
    }

    private UserManagementAuthorizationClient clientWithBreaker(int window) {
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        CircuitBreaker breaker = CircuitBreakerConfiguration.registry(
                new CircuitBreakerProperties(window, window, 50, Duration.ofMinutes(5), 1))
            .circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT);
        return new UserManagementAuthorizationClient(base, "case-client", "case-secret", base + "/oauth2/token",
            "user-management/authorization.check", Duration.ofMillis(500), breaker);
    }
}
