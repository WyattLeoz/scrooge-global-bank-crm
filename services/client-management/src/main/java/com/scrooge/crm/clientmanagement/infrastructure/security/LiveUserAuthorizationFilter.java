package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.Actor;
import com.scrooge.crm.clientmanagement.domain.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.CurrentSessionRejectedException;
import com.scrooge.crm.clientmanagement.domain.DependencyUnavailableException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

final class LiveUserAuthorizationFilter extends OncePerRequestFilter {

    private static final String USER_INITIATED_HEADER = "X-CRM-User-Initiated";
    private final ClientOperationAuthorizationService authorization;
    private final SecurityProblemHandler problemHandler;

    LiveUserAuthorizationFilter(
        ClientOperationAuthorizationService authorization,
        SecurityProblemHandler problemHandler
    ) {
        this.authorization = authorization;
        this.problemHandler = problemHandler;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if ("true".equals(System.getProperty("crm.local-test"))
            && path.equals("/api/v1/local-test/mailbox")) {
            return true;
        }
        return !(path.equals("/api") || path.startsWith("/api/"));
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        if (current == null || !(current.getPrincipal() instanceof AccessTokenIdentity identity)) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            Actor actor = authorization.authorizeApiRequest(
                identity,
                "true".equalsIgnoreCase(request.getHeader(USER_INITIATED_HEADER)),
                correlationId(request)
            );
            var enriched = UsernamePasswordAuthenticationToken.authenticated(
                actor,
                current.getCredentials(),
                current.getAuthorities()
            );
            enriched.setDetails(current.getDetails());
            SecurityContextHolder.getContext().setAuthentication(enriched);
            filterChain.doFilter(request, response);
        } catch (CurrentSessionRejectedException exception) {
            problemHandler.currentSessionRejected(request, response);
        } catch (ClientForbiddenException exception) {
            problemHandler.currentUserForbidden(request, response);
        } catch (DependencyUnavailableException exception) {
            problemHandler.authorizationDependencyUnavailable(request, response);
        }
    }

    private String correlationId(HttpServletRequest request) {
        Object value = request.getAttribute(CorrelationIdFilter.ATTRIBUTE);
        return value instanceof String string ? string : "unavailable";
    }
}
