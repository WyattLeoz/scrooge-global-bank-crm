package com.scrooge.crm.clientrequest.infrastructure.security;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import com.scrooge.crm.clientrequest.domain.DependencyUnavailableException;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.util.Set;
import org.springframework.test.web.client.ExpectedCount;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

class StaffReadScopeAdapterTest {
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final CircuitBreakerRegistry breakers = CircuitBreakerConfiguration.registry(
        new CircuitBreakerProperties(4, 4, 50, java.time.Duration.ofMinutes(5), 1));
    private final StaffReadScopeAdapter scope = new StaffReadScopeAdapter(builder.build(), "https://clients.test", breakers);
    @AfterEach void clear() { SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); }
    @Test void theCallersUserIdIsReadFromTheCurrentRequestOnly() {
        assertThat(scope.userId()).isEmpty();
        var request = new MockHttpServletRequest("GET", "/api/v1/cases");
        java.util.UUID id = java.util.UUID.randomUUID();
        request.setAttribute(StaffReadGuard.USER_ID, id);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertThat(scope.userId()).contains(id);
    }
    @Test void administratorClientScopeIsPaginatedAndDeniedClientReadsStayDenied() {
        var request = new MockHttpServletRequest("GET", "/api/v1/cases");
        request.setAttribute(StaffReadGuard.ROLE, "ADMIN");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
            Jwt.withTokenValue("original").header("alg", "RS256").subject("admin-sub").build()));
        String client = "00000000-0000-0000-0000-000000000001";
        server.expect(requestTo("https://clients.test/api/v1/clients?page=0&size=100")).andExpect(header("Authorization", "Bearer original"))
            .andRespond(withSuccess("{\"items\":[{\"clientId\":\"" + client + "\"}],\"page\":{\"totalPages\":2}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://clients.test/api/v1/clients?page=1&size=100"))
            .andRespond(withSuccess("{\"items\":[],\"page\":{\"totalPages\":2}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://clients.test/api/v1/clients/" + client)).andRespond(withResourceNotFound());
        assertThat(scope.clientIds()).isEqualTo(Set.of(client));
        assertThat(scope.canReadClient(client)).isFalse();
        server.verify();
    }
    @Test void aRoleHeaderCannotCreateAnAdministratorReadScope() {
        var request = new MockHttpServletRequest("GET", "/api/v1/cases"); request.addHeader("X-Role", "ADMIN");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertThat(scope.isAdministrator()).isFalse();
        assertThat(scope.isAdministratorCaller()).isFalse();
        assertThat(scope.clientIds()).isEmpty();
    }
    @Test void anAdministratorCallerIsKnownFromTheLiveRoleWhateverTheMethod() {
        for (String role : new String[] {"ADMIN", "ROOT_ADMIN", "AGENT"}) {
            var request = new MockHttpServletRequest("POST", "/api/v1/cases/handovers");
            request.setAttribute(StaffReadGuard.ROLE, role);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            assertThat(scope.isAdministratorCaller()).as(role).isEqualTo(!"AGENT".equals(role));
            assertThat(scope.isAdministrator()).as("reads stay GET-only").isFalse();
        }
    }

    @Test void repeatedFailuresOpenTheBreakerAndAdministratorReadsAre503WithoutCallingClientManagement() {
        asAdministrator();
        String client = "00000000-0000-0000-0000-000000000001";
        server.expect(ExpectedCount.times(4), requestTo("https://clients.test/api/v1/clients/" + client)).andRespond(withServerError());
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> scope.canReadClient(client)).isInstanceOf(DependencyUnavailableException.class);
        }
        assertThat(breakers.circuitBreaker(CircuitBreakerConfiguration.CLIENT_MANAGEMENT).getState())
            .isEqualTo(CircuitBreaker.State.OPEN);

        // Neither call reaches the mock server, which expects no more requests.
        assertThatThrownBy(() -> scope.canReadClient(client)).isInstanceOf(DependencyUnavailableException.class);
        assertThatThrownBy(scope::clientIds).isInstanceOf(DependencyUnavailableException.class);
        server.verify();
    }

    @Test void deniedReadsAreAnswersAndDoNotOpenTheBreaker() {
        asAdministrator();
        String client = "00000000-0000-0000-0000-000000000002";
        server.expect(ExpectedCount.times(6), requestTo("https://clients.test/api/v1/clients/" + client)).andRespond(withStatus(
            org.springframework.http.HttpStatus.FORBIDDEN));
        for (int i = 0; i < 6; i++) assertThat(scope.canReadClient(client)).isFalse();
        assertThat(breakers.circuitBreaker(CircuitBreakerConfiguration.CLIENT_MANAGEMENT).getState())
            .isEqualTo(CircuitBreaker.State.CLOSED);
        server.verify();
    }

    private static void asAdministrator() {
        var request = new MockHttpServletRequest("GET", "/api/v1/cases");
        request.setAttribute(StaffReadGuard.ROLE, "ADMIN");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(
            Jwt.withTokenValue("original").header("alg", "RS256").subject("admin-sub").build()));
    }
}
