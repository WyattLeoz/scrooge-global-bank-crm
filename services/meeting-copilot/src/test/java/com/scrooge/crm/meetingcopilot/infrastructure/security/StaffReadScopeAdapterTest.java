package com.scrooge.crm.meetingcopilot.infrastructure.security;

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
    @Test void liveRoleLookupForwardsTheBearerAndRejectsDisabledOrUnknownProfiles() {
        for (String body : new String[] {"{\"role\":\"ADMIN\",\"status\":\"DISABLED\"}", "{\"role\":\"UNKNOWN\",\"status\":\"ACTIVE\"}"}) {
            server.expect(requestTo("https://users.test/api/v1/me")).andExpect(header("Authorization", "Bearer original"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        }
        assertThatThrownBy(() -> scope.currentRole("Bearer original")).isInstanceOf(org.springframework.web.client.HttpClientErrorException.class);
        assertThatThrownBy(() -> scope.currentRole("Bearer original")).isInstanceOf(org.springframework.web.client.HttpClientErrorException.class);
        server.verify();
    }
    @Test void currentAdministratorRoleIsReadFromUserManagement() {
        server.expect(requestTo("https://users.test/api/v1/me")).andExpect(header("Authorization", "Bearer original"))
            .andRespond(withSuccess("{\"role\":\"ROOT_ADMIN\",\"status\":\"ACTIVE\"}", MediaType.APPLICATION_JSON));
        assertThat(scope.currentRole("Bearer original")).isEqualTo("ROOT_ADMIN");
        server.verify();
    }
    @Test void administratorClientScopeIsPaginatedAndDeniedClientReadsStayDenied() {
        var request = new MockHttpServletRequest("GET", "/api/v1/meetings");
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
        var request = new MockHttpServletRequest("GET", "/api/v1/meetings"); request.addHeader("X-Role", "ADMIN");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
        assertThat(scope.isAdministrator()).isFalse();
        assertThat(scope.clientIds()).isEmpty();
    }
}
