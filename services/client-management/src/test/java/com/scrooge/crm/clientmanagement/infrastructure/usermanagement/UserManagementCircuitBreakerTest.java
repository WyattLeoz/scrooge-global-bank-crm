package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDependencyException;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationFailureReason;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import com.scrooge.crm.clientmanagement.infrastructure.resilience.CircuitBreakerConfiguration;
import com.scrooge.crm.clientmanagement.infrastructure.resilience.CircuitBreakerProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

/** User Management's breaker: it opens on repeated failures, then fails closed without calling User Management. */
class UserManagementCircuitBreakerTest {

    private static final String CHECKS = "https://user-management.example.internal/internal/v1/authorization-checks";
    private static final int WINDOW = 4;

    private final CircuitBreakerRegistry breakers = CircuitBreakerConfiguration.registry(
        new CircuitBreakerProperties(WINDOW, WINDOW, 50, Duration.ofMinutes(5), 1));
    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://user-management.example.internal");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

    @Test
    void repeatedFailuresOpenTheBreakerAndTheNextCheckFailsClosedWithoutCallingUserManagement() {
        var adapter = new UserManagementAuthorizationAdapter(builder.build(), breakers);
        server.expect(ExpectedCount.times(WINDOW), requestTo(CHECKS)).andRespond(withServerError());

        for (int i = 0; i < WINDOW; i++) {
            assertThatThrownBy(() -> adapter.check(check())).isInstanceOf(AuthorizationDependencyException.class);
        }
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // A further request would fail the mock server's expectation; the open breaker never sends it.
        assertThatThrownBy(() -> adapter.check(check()))
            .isInstanceOfSatisfying(AuthorizationDependencyException.class, failure ->
                assertThat(failure.reason()).isEqualTo(AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE));
        server.verify();
    }

    @Test
    void anOpenBreakerEndsTheRequestAs503NeverAsAllowed() throws Exception {
        var adapter = new UserManagementAuthorizationAdapter(builder.build(), breakers);
        breaker().transitionToOpenState();
        var legalEntity = new LegalEntityContext("SG-TEST-ENTITY");
        var service = new ClientOperationAuthorizationService(adapter,
            new AuthorizationAuditRecorder(mock(AuthorizationAuditOutboxPort.class), legalEntity,
                Clock.fixed(Instant.parse("2026-11-03T00:00:00Z"), ZoneOffset.UTC)),
            legalEntity);

        assertThatThrownBy(() -> service.authorizeApiRequest(identity(), true, "correlation-open"))
            .isInstanceOf(DependencyUnavailableException.class);

        var mvc = MockMvcBuilders.standaloneSetup(new GuardedController(service))
            .setControllerAdvice(new GlobalExceptionHandler()).build();
        mvc.perform(get("/guarded")).andExpect(status().isServiceUnavailable());
        server.verify();
    }

    private CircuitBreaker breaker() {
        return breakers.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT);
    }

    private static AuthorizationCheck check() {
        return new AuthorizationCheck("cognito-sub", "refresh-family-id", Instant.parse("2026-11-03T00:00:00Z"), true, true);
    }

    private static AccessTokenIdentity identity() {
        return new AccessTokenIdentity("cognito-sub", "refresh-family-id", Instant.parse("2026-11-03T00:00:00Z"),
            "client-id", Set.of("client-management/clients.read"));
    }

    @RestController
    static class GuardedController {
        private final ClientOperationAuthorizationService service;

        GuardedController(ClientOperationAuthorizationService service) {
            this.service = service;
        }

        @GetMapping("/guarded")
        String guarded() {
            service.authorizeApiRequest(identity(), true, "correlation-open");
            return "allowed";
        }
    }
}
