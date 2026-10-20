package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

class LocalIdentityAuthenticationFilterTest {

    private final LocalIdentityCatalog catalog = new LocalIdentityCatalog(Scopes.cognito());
    private final SecurityProblemHandler problems = new SecurityProblemHandler(new ObjectMapper());
    private final LocalIdentityAuthenticationFilter filter =
        new LocalIdentityAuthenticationFilter(catalog, problems, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void missingHeaderLeavesTheRequestUnauthenticated() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/clients");
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);
        assertThat(chain.getRequest()).isNotNull();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void aGrantedPresetAuthenticatesWithItsScopesAsAuthorities() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/clients");
        request.addHeader(LocalIdentityAuthenticationFilter.HEADER, "agent.active-assigned");
        var chain = new MockFilterChain();
        filter.doFilter(request, new MockHttpServletResponse(), chain);

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.getPrincipal()).isInstanceOf(AccessTokenIdentity.class);
        assertThat(((AccessTokenIdentity) authentication.getPrincipal()).subject())
            .isEqualTo(catalog.require("agent.active-assigned").userId().toString());
        assertThat(authentication.getAuthorities()).extracting("authority")
            .contains("SCOPE_client-management/clients.read", "SCOPE_client-management/clients.write");
    }

    @Test
    void anUnknownPresetIsRejectedDeterministically() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/clients");
        request.addHeader(LocalIdentityAuthenticationFilter.HEADER, "totally-unknown");
        var response = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("authentication-required");
        assertThat(chain.getRequest()).isNull();
    }

    @Test
    void anUnauthenticatedPresetIsRejected() throws Exception {
        var request = new MockHttpServletRequest("GET", "/api/v1/clients");
        request.addHeader(LocalIdentityAuthenticationFilter.HEADER, "session.expired");
        var response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }
}
