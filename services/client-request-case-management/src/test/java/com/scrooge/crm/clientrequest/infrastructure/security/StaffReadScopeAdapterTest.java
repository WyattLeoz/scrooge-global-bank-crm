package com.scrooge.crm.clientrequest.infrastructure.security;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import java.util.Set;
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
    private final StaffReadScopeAdapter scope = new StaffReadScopeAdapter(builder.build(), "https://users.test", "https://clients.test");
    @AfterEach void clear() { SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); }
    @Test void liveRoleLookupForwardsTheBearerAndRejectsDisabledUnknownOrIdlessProfiles() {
        String id = "\"id\":\"3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f\",";
        // Disabled, an unknown role, and an active Agent with no id, which cases could not be assigned by.
        for (String body : new String[] {"{" + id + "\"role\":\"ADMIN\",\"status\":\"DISABLED\"}",
            "{" + id + "\"role\":\"UNKNOWN\",\"status\":\"ACTIVE\"}", "{\"role\":\"AGENT\",\"status\":\"ACTIVE\"}"}) {
            server.expect(requestTo("https://users.test/api/v1/me")).andExpect(header("Authorization", "Bearer original"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        }
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> scope.currentRole("Bearer original")).isInstanceOf(org.springframework.web.client.HttpClientErrorException.class);
        }
        server.verify();
    }
    @Test void currentAdministratorRoleIsReadFromUserManagement() {
        server.expect(requestTo("https://users.test/api/v1/me")).andExpect(header("Authorization", "Bearer original"))
            .andRespond(withSuccess("{\"id\":\"3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f\",\"role\":\"ROOT_ADMIN\",\"status\":\"ACTIVE\"}",
                MediaType.APPLICATION_JSON));
        assertThat(scope.currentStaff("Bearer original")).isEqualTo(new StaffReadScopeAdapter.Staff(
            "ROOT_ADMIN", java.util.UUID.fromString("3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f")));
        server.verify();
    }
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
}
