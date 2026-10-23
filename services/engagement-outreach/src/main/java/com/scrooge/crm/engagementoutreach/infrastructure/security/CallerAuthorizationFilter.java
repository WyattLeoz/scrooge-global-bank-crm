package com.scrooge.crm.engagementoutreach.infrastructure.security;

import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationDecision;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationPort;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationRequest;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationUnavailableException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Runs after the token and its scope have been checked: asks {@link AuthorizationPort} who the
 * caller is, on every request, and replaces the principal with that {@code CallerIdentity}.
 * Fails closed: a denial is 401/403, an unavailable dependency is 503, and nothing is cached
 * (ADR 0001). Pattern from client-management's {@code LiveUserAuthorizationFilter}.
 */
final class CallerAuthorizationFilter extends OncePerRequestFilter {

    /** Set by the frontend on requests a person made, as opposed to background polling. */
    static final String USER_INITIATED_HEADER = "X-CRM-User-Initiated";

    private static final Logger LOG = LoggerFactory.getLogger(CallerAuthorizationFilter.class);

    private final AuthorizationPort authorization;
    private final SecurityProblemHandler problems;

    CallerAuthorizationFilter(AuthorizationPort authorization, SecurityProblemHandler problems) {
        this.authorization = authorization;
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            // Not reachable for /api/** (authorization rules demand a token), but never grant by default.
            problems.commence(request, response, null);
            return;
        }
        Jwt jwt = token.getToken();
        AuthorizationRequest check = new AuthorizationRequest(jwt.getSubject(), jwt.getClaimAsString("origin_jti"),
                jwt.getClaimAsInstant("auth_time"), "true".equalsIgnoreCase(request.getHeader(USER_INITIATED_HEADER)));

        AuthorizationDecision decision;
        try {
            decision = authorization.authorize(check);
        } catch (AuthorizationUnavailableException e) {
            LOG.warn("Authorization dependency unavailable; refusing request", e);
            problems.authorizationUnavailable(request, response);
            return;
        }

        switch (decision) {
            case AuthorizationDecision.Granted granted -> {
                var caller = UsernamePasswordAuthenticationToken.authenticated(
                        granted.caller(), token.getCredentials(), token.getAuthorities());
                caller.setDetails(token.getDetails());
                SecurityContextHolder.getContext().setAuthentication(caller);
                chain.doFilter(request, response);
            }
            case AuthorizationDecision.Denied denied when denied.reason().requiresReauthentication() ->
                    problems.sessionNotAuthorized(request, response);
            case AuthorizationDecision.Denied denied -> problems.userNotAuthorized(request, response);
        }
    }
}
