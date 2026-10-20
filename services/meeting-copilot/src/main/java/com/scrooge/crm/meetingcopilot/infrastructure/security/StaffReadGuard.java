package com.scrooge.crm.meetingcopilot.infrastructure.security;

import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/** Live role checks protect mutations independently of hidden frontend controls. */
@Component
public class StaffReadGuard {
    static final String ROLE = "crm.trusted-staff-role";
    private final StaffReadScopeAdapter scope;
    public StaffReadGuard(StaffReadScopeAdapter scope) { this.scope = scope; }

    public void configure(HttpSecurity http) {
        http.addFilterAfter(filter(), AuthorizationFilter.class);
    }

    OncePerRequestFilter filter() {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws IOException, ServletException {
                if (!request.getRequestURI().startsWith(request.getContextPath() + "/api/") ||
                    !(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken)) {
                    chain.doFilter(request, response); return;
                }
                try {
                    String role = scope.currentRole();
                    request.setAttribute(ROLE, role);
                    if (!"AGENT".equals(role) && !(("ADMIN".equals(role) || "ROOT_ADMIN".equals(role)) && "GET".equals(request.getMethod()) &&
                        request.getRequestURI().substring(request.getContextPath().length()).matches(
                            "/api/v1/(cases(?:/[^/]+)?|meetings(?:/[^/]+(?:/chats(?:/[^/]+/messages)?|/conversation/messages|/context-snapshots/latest)?)?|documents/[^/]+(?:/sources)?)"))) {
                        problem(response, 403); return;
                    }
                } catch (org.springframework.web.client.RestClientResponseException e) {
                    problem(response, e.getStatusCode().value() == 401 ? 401 : e.getStatusCode().value() == 403 ? 403 : 503); return;
                } catch (RuntimeException e) { problem(response, 503); return; }
                chain.doFilter(request, response);
            }
        };
    }

    private static void problem(HttpServletResponse response, int status) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.getWriter().write("{\"status\":" + status + ",\"title\":\"Staff access unavailable\",\"detail\":\"Access could not be authorized for this operation.\"}");
    }
}
