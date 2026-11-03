package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDependencyException;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationFailureReason;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import java.time.Instant;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.web.client.RestClient;

class UserManagementAuthorizationAdapterTest {

    @Test
    void exactContractUsesMachineBearerWithoutForwardingHumanToken() {
        RestClient.Builder builder = RestClient.builder()
            .baseUrl("https://user-management.example.internal")
            .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer synthetic-machine-token");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        UserManagementAuthorizationAdapter adapter = new UserManagementAuthorizationAdapter(builder.build(), CircuitBreakerRegistry.ofDefaults());

        server.expect(ExpectedCount.twice(), requestTo(
                "https://user-management.example.internal/internal/v1/authorization-checks"
            ))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer synthetic-machine-token"))
            .andExpect(content().json("""
                {
                  "subject": "cognito-sub",
                  "originJti": "refresh-family-id",
                  "authTime": "2026-09-18T05:59:00Z",
                  "activityEligible": true,
                  "userInitiated": true
                }
                """))
            .andRespond(withSuccess("""
                {
                  "granted": true,
                  "userId": "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1",
                  "role": "AGENT",
                  "accountStatus": "ACTIVE",
                  "denialReason": null,
                  "checkedAt": "2026-09-18T06:00:00Z"
                }
                """, MediaType.APPLICATION_JSON));

        var decision = adapter.check(check());
        var secondDecision = adapter.check(check());

        assertThat(decision.granted()).isTrue();
        assertThat(decision.role()).isEqualTo(UserRole.AGENT);
        assertThat(secondDecision.granted()).isTrue();
        server.verify();
    }

    @Test
    void rootAdminRoleFromContractIsParsedRatherThanTreatedAsInvalid() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://user-management.example.internal");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        UserManagementAuthorizationAdapter adapter = new UserManagementAuthorizationAdapter(builder.build(), CircuitBreakerRegistry.ofDefaults());
        server.expect(requestTo("https://user-management.example.internal/internal/v1/authorization-checks"))
            .andRespond(withSuccess("""
                {
                  "granted": true,
                  "userId": "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1",
                  "role": "ROOT_ADMIN",
                  "accountStatus": "ACTIVE",
                  "denialReason": null,
                  "checkedAt": "2026-09-18T06:00:00Z"
                }
                """, MediaType.APPLICATION_JSON));

        var decision = adapter.check(check());

        assertThat(decision.role()).isEqualTo(UserRole.ROOT_ADMIN);
        server.verify();
    }

    @Test
    void invalidResponseFailsClosed() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://user-management.example.internal");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        UserManagementAuthorizationAdapter adapter = new UserManagementAuthorizationAdapter(builder.build(), CircuitBreakerRegistry.ofDefaults());
        server.expect(requestTo("https://user-management.example.internal/internal/v1/authorization-checks"))
            .andRespond(withSuccess("""
                {"granted":true,"checkedAt":"2026-09-18T06:00:00Z"}
                """, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> adapter.check(check()))
            .isInstanceOfSatisfying(AuthorizationDependencyException.class, exception ->
                assertThat(exception.reason()).isEqualTo(AuthorizationFailureReason.INVALID_RESPONSE));
        server.verify();
    }

    @Test
    void dependencyErrorFailsClosedWithoutRetry() {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://user-management.example.internal");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        UserManagementAuthorizationAdapter adapter = new UserManagementAuthorizationAdapter(builder.build(), CircuitBreakerRegistry.ofDefaults());
        server.expect(requestTo("https://user-management.example.internal/internal/v1/authorization-checks"))
            .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.check(check()))
            .isInstanceOfSatisfying(AuthorizationDependencyException.class, exception ->
                assertThat(exception.reason()).isEqualTo(AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE));
        server.verify();
    }

    private AuthorizationCheck check() {
        return new AuthorizationCheck(
            "cognito-sub",
            "refresh-family-id",
            Instant.parse("2026-09-18T05:59:00Z"),
            true,
            true
        );
    }
}
