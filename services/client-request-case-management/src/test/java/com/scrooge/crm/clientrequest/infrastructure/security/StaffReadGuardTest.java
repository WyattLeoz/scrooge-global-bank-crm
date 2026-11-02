package com.scrooge.crm.clientrequest.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import jakarta.servlet.FilterChain;

class StaffReadGuardTest {
    private final UserManagementAuthorizationClient users = mock(UserManagementAuthorizationClient.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<JwtDecoder> decoders = mock(ObjectProvider.class);
    private final StaffReadGuard guard = new StaffReadGuard(users, decoders);
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    private static final java.util.UUID USER = java.util.UUID.fromString("3f2b8c1e-7a44-4c1d-9e0f-1a2b3c4d5e6f");
    private static final Jwt TOKEN = Jwt.withTokenValue("validated-bearer").header("alg", "RS256").subject("staff-sub").build();
    private MockHttpServletRequest last;
    private MockHttpServletResponse call(String method, String path, String role) throws Exception {
        when(users.check(any(), anyBoolean())).thenReturn(new UserManagementAuthorizationClient.Staff(role, USER));
        return call(method, path);
    }
    private MockHttpServletResponse call(String method, String path) throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(TOKEN));
        var response = new MockHttpServletResponse();
        var request = new MockHttpServletRequest(method, path);
        last = request;
        request.addHeader("X-Role", "AGENT"); // An untrusted header cannot turn an admin into an Agent.
        guard.filter().doFilter(request, response, (req, res) -> ((jakarta.servlet.http.HttpServletResponse)res).setStatus(204));
        return response;
    }
    @Test void bothAdministratorRolesCanBrowseOnlyStoredWorkspaceReads() throws Exception {
        for (String role : new String[] {"ADMIN", "ROOT_ADMIN"}) {
            for (String path : new String[] {"/api/v1/cases", "/api/v1/cases/CASE-2026-1", "/api/v1/cases/CASE-2026-1/meetings"})
                assertThat(call("GET", path, role).getStatus()).as(role + " " + path).isEqualTo(204);
            for (String method : new String[] {"POST", "PATCH", "PUT", "DELETE"}) {
                assertThat(call(method, "/api/v1/cases/CASE-2026-1", role).getStatus()).isEqualTo(403);
                assertThat(call(method, "/api/v1/cases/CASE-2026-1/meetings", role).getStatus()).isEqualTo(403);
            }
            for (String path : new String[] {"/api/v1/mailbox/status", "/api/v1/cases/CASE-1/attachments/a1",
                "/api/v1/cases/CASE-1/client-context", "/api/v1/mailbox/meeting-sources"})
                assertThat(call("GET", path, role).getStatus()).isEqualTo(403);
        }
    }
    @Test void bothAdministratorRolesCanMoveOpenCasesWithTransferredClientsAndNothingElse() throws Exception {
        for (String role : new String[] {"ADMIN", "ROOT_ADMIN"}) {
            assertThat(call("POST", "/api/v1/cases/handovers", role).getStatus()).as(role).isEqualTo(204);
            assertThat(call("POST", "/api/v1/cases/handovers/extra", role).getStatus()).isEqualTo(403);
            assertThat(call("POST", "/api/v1/cases", role).getStatus()).isEqualTo(403);
        }
    }
    @Test void anAgentRetainsTheirExistingActionsButUnknownRolesFailClosed() throws Exception {
        assertThat(call("PATCH", "/api/v1/cases/CASE-2026-1", "AGENT").getStatus()).isEqualTo(204);
        assertThat(call("POST", "/api/v1/cases", "AGENT").getStatus()).isEqualTo(204);
        assertThat(call("GET", "/api/v1/cases", "UNKNOWN").getStatus()).isEqualTo(403);
    }
    @Test void theCallersUserManagementIdComesFromTheSameLiveCheck() throws Exception {
        assertThat(call("GET", "/api/v1/cases", "AGENT").getStatus()).isEqualTo(204);
        assertThat(last.getAttribute(StaffReadGuard.USER_ID)).isEqualTo(USER);
        verify(users).check(eq(TOKEN), eq(false));
    }
    @Test void aDeniedCheckIs403AndAnEndedSessionIs401() throws Exception {
        when(users.check(any(), anyBoolean())).thenThrow(new UserManagementAuthorizationClient.StaffAccessDenied(403));
        assertThat(call("GET", "/api/v1/cases").getStatus()).isEqualTo(403);
        reset(users);
        when(users.check(any(), anyBoolean())).thenThrow(new UserManagementAuthorizationClient.StaffAccessDenied(401));
        assertThat(call("GET", "/api/v1/cases").getStatus()).isEqualTo(401);
    }
    @Test void aLiveLookupFailureDoesNotUseAnyPreviousRole() throws Exception {
        assertThat(call("GET", "/api/v1/cases", "ADMIN").getStatus()).isEqualTo(204);
        when(users.check(any(), anyBoolean())).thenThrow(new IllegalStateException("unavailable"));
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        guard.filter().doFilter(new MockHttpServletRequest("GET", "/api/v1/cases"), response, chain);
        assertThat(response.getStatus()).isEqualTo(503);
        verifyNoInteractions(chain);
    }
    @Test void aLocalProviderBearerWithoutADecoderIs503NotABypass() throws Exception {
        when(decoders.getIfAvailable()).thenReturn(null);
        var request = new MockHttpServletRequest("GET", "/api/v1/cases");
        request.addHeader("Authorization", "Bearer a.b.c");
        var response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        guard.filter().doFilter(request, response, chain);
        assertThat(response.getStatus()).isEqualTo(503);
        verifyNoInteractions(chain, users);
    }
    @Test void aLocalProviderBearerIsCheckedWithTheDecodedToken() throws Exception {
        JwtDecoder decoder = mock(JwtDecoder.class);
        when(decoders.getIfAvailable()).thenReturn(decoder);
        when(decoder.decode("a.b.c")).thenReturn(TOKEN);
        when(users.check(TOKEN, true)).thenReturn(new UserManagementAuthorizationClient.Staff("AGENT", USER));
        var request = new MockHttpServletRequest("GET", "/api/v1/cases");
        request.addHeader("Authorization", "Bearer a.b.c");
        request.addHeader("X-CRM-User-Initiated", "true");
        var response = new MockHttpServletResponse();
        guard.filter().doFilter(request, response, (req, res) -> ((jakarta.servlet.http.HttpServletResponse)res).setStatus(204));
        assertThat(response.getStatus()).isEqualTo(204);
    }
}
