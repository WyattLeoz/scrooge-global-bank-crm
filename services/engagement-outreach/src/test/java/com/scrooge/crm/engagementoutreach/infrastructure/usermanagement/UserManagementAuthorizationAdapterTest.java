package com.scrooge.crm.engagementoutreach.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationDecision;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationRequest;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationUnavailableException;
import com.scrooge.crm.engagementoutreach.domain.access.CallerIdentity;
import com.scrooge.crm.engagementoutreach.domain.access.DenialReason;
import com.scrooge.crm.engagementoutreach.domain.access.Role;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResiliencePolicy;
import com.scrooge.crm.engagementoutreach.support.IntegrationFixtures;
import com.scrooge.crm.engagementoutreach.support.StubServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The User Management check against a stub: answers, failures, timeouts, breaker and bulkhead (ADR 0001). */
class UserManagementAuthorizationAdapterTest {

    private static final String CHECKS = "/internal/v1/authorization-checks";
    private static final String MAYA = "a1111111-1111-4111-8111-111111111111";
    private static final AuthorizationRequest REQUEST = new AuthorizationRequest(MAYA, "origin-jti", Instant.now(), true);

    private StubServer stub;
    private IntegrationClients clients;

    @BeforeEach
    void start() throws Exception {
        stub = new StubServer();
        clients = new IntegrationClients(IntegrationFixtures.propertiesFor(stub));
    }

    @AfterEach
    void stop() {
        stub.close();
    }

    private UserManagementAuthorizationAdapter adapter() {
        return new UserManagementAuthorizationAdapter(clients);
    }

    private UserManagementAuthorizationAdapter adapter(ResiliencePolicy policy) {
        return new UserManagementAuthorizationAdapter(clients, policy);
    }

    private void grants() {
        stub.answer(CHECKS, 200, """
                {"granted":true,"userId":"%s","role":"AGENT","accountStatus":"ACTIVE","denialReason":null,
                 "checkedAt":"2026-10-13T02:00:00Z"}""".formatted(MAYA));
    }

    @Test
    void aGrantIsTheCallerWithTheirRole() {
        grants();

        assertThat(adapter().authorize(REQUEST))
                .isEqualTo(new AuthorizationDecision.Granted(new CallerIdentity(MAYA, Role.AGENT)));
        assertThat(stub.bodies(CHECKS).getFirst()).contains("\"subject\":\"" + MAYA + "\"", "\"originJti\":\"origin-jti\"",
                "\"userInitiated\":true");
        assertThat(stub.hits(StubServer.TOKEN_PATH)).isEqualTo(1);
    }

    @Test
    void aDenialIsADenialWithItsReason() {
        stub.answer(CHECKS, 200, """
                {"granted":false,"userId":null,"role":null,"accountStatus":null,
                 "denialReason":"SESSION_EXPIRED_INACTIVITY","checkedAt":"2026-10-13T02:00:00Z"}""");

        assertThat(adapter().authorize(REQUEST))
                .isEqualTo(new AuthorizationDecision.Denied(DenialReason.SESSION_EXPIRED_INACTIVITY));
    }

    @Test
    void aServerErrorIsUnavailableNeverGranted() {
        stub.answer(CHECKS, 500, "{}");

        assertThatThrownBy(() -> adapter().authorize(REQUEST)).isInstanceOf(AuthorizationUnavailableException.class);
    }

    @Test
    void aGrantWithoutARoleIsNotTrusted() {
        stub.answer(CHECKS, 200, "{\"granted\":true,\"userId\":\"" + MAYA + "\",\"role\":null}");

        assertThatThrownBy(() -> adapter().authorize(REQUEST)).isInstanceOf(AuthorizationUnavailableException.class);
    }

    @Test
    void aSlowAnswerFailsWithinTheBudget() {
        stub.answer(CHECKS, 200, "{}", Duration.ofMillis(1500));
        UserManagementAuthorizationAdapter adapter = adapter();
        grants();
        adapter.authorize(REQUEST);   // the token is fetched once, outside the measurement
        stub.answer(CHECKS, 200, "{}", Duration.ofMillis(1500));

        long started = System.nanoTime();
        assertThatThrownBy(() -> adapter.authorize(REQUEST)).isInstanceOf(AuthorizationUnavailableException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(800));
    }

    @Test
    void theBreakerOpensAfterAHundredFailuresAndThenAnswersWithoutCalling() {
        stub.answer(CHECKS, 503, "{}");
        UserManagementAuthorizationAdapter adapter = adapter();
        for (int i = 0; i < 99; i++) {
            assertThatThrownBy(() -> adapter.authorize(REQUEST)).isInstanceOf(AuthorizationUnavailableException.class);
        }
        assertThat(adapter.guard().state()).isEqualTo(CircuitBreaker.State.CLOSED);
        for (int i = 0; i < 1; i++) {
            assertThatThrownBy(() -> adapter.authorize(REQUEST)).isInstanceOf(AuthorizationUnavailableException.class);
        }
        assertThat(adapter.guard().state()).isEqualTo(CircuitBreaker.State.OPEN);
        int callsSoFar = stub.hits(CHECKS);

        long started = System.nanoTime();
        assertThatThrownBy(() -> adapter.authorize(REQUEST)).isInstanceOf(AuthorizationUnavailableException.class);

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofMillis(50));
        assertThat(stub.hits(CHECKS)).isEqualTo(callsSoFar);
    }

    @Test
    void denialsDoNotOpenTheBreaker() {
        stub.answer(CHECKS, 200, "{\"granted\":false,\"denialReason\":\"ACCOUNT_NOT_ACTIVE\"}");
        UserManagementAuthorizationAdapter adapter = adapter();

        for (int i = 0; i < 25; i++) {
            assertThat(adapter.authorize(REQUEST)).isInstanceOf(AuthorizationDecision.Denied.class);
        }
        assertThat(adapter.guard().state()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void anOpenBreakerRecoversThroughHalfOpenProbes() throws Exception {
        UserManagementAuthorizationAdapter adapter = adapter(new ResiliencePolicy("um-test", Duration.ofMillis(100),
                Duration.ofMillis(250), 4, 50, Duration.ofMillis(200), 3, 50));
        stub.answer(CHECKS, 500, "{}");
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> adapter.authorize(REQUEST)).isInstanceOf(AuthorizationUnavailableException.class);
        }
        assertThat(adapter.guard().state()).isEqualTo(CircuitBreaker.State.OPEN);

        Thread.sleep(300);
        grants();
        for (int i = 0; i < 3; i++) {
            assertThat(adapter.authorize(REQUEST)).isInstanceOf(AuthorizationDecision.Granted.class);
        }

        assertThat(adapter.guard().state()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void callsBeyondTheBulkheadAreRejectedAtOnce() throws Exception {
        UserManagementAuthorizationAdapter adapter = adapter(new ResiliencePolicy("um-test", Duration.ofMillis(100),
                Duration.ofSeconds(2), 20, 50, Duration.ofSeconds(10), 3, 1));
        grants();
        adapter.authorize(REQUEST);   // fetch the token first
        stub.answer(CHECKS, 200, """
                {"granted":true,"userId":"%s","role":"AGENT"}""".formatted(MAYA), Duration.ofMillis(400));

        List<CompletableFuture<Object>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            calls.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return adapter.authorize(REQUEST);
                } catch (AuthorizationUnavailableException e) {
                    return e;
                }
            }));
            Thread.sleep(50);
        }

        List<Object> results = calls.stream().map(CompletableFuture::join).toList();
        assertThat(results).filteredOn(r -> r instanceof AuthorizationUnavailableException).hasSize(1);
        assertThat(results).filteredOn(r -> r instanceof AuthorizationDecision.Granted).hasSize(1);
    }

    @Test
    void aTokenEndpointFailureIsUnavailable() {
        stub.answer(StubServer.TOKEN_PATH, 500, "{}");
        grants();

        assertThatThrownBy(() -> adapter().authorize(REQUEST)).isInstanceOf(AuthorizationUnavailableException.class);
    }
}
