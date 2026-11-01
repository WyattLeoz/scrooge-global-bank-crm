package com.scrooge.crm.clientrequest.infrastructure.security;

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
    static final String USER_ID = "crm.trusted-staff-user-id";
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
                    (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken) &&
                     !hasProviderBearer(request))) {
                    chain.doFilter(request, response); return;
                }
                try {
                    StaffReadScopeAdapter.Staff staff = SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken
                        ? scope.currentStaff() : scope.currentStaff(request.getHeader("Authorization"));
                    String role = staff.role();
                    request.setAttribute(ROLE, role);
                    if (staff.userId() != null) request.setAttribute(USER_ID, staff.userId());
                    String path = request.getRequestURI().substring(request.getContextPath().length());
                    boolean admin = "ADMIN".equals(role) || "ROOT_ADMIN".equals(role);
                    boolean read = "GET".equals(request.getMethod()) && path.matches("/api/v1/cases(?:/[^/]+(?:/meetings)?)?");
                    // After a client transfer, an admin moves the clients' open cases to their new agents.
                    boolean handover = "POST".equals(request.getMethod()) && path.equals("/api/v1/cases/handovers");
                    if (!"AGENT".equals(role) && !(admin && (read || handover))) {
                        problem(response, 403); return;
                    }
                } catch (org.springframework.web.client.RestClientResponseException e) {
                    problem(response, e.getStatusCode().value() == 401 ? 401 : e.getStatusCode().value() == 403 ? 403 : 503); return;
                } catch (RuntimeException e) { problem(response, 503); return; }
                chain.doFilter(request, response);
            }
        };
    }

    // The local profile still supports its explicit fake-Agent header workflow. A real provider
    // bearer is checked by User Management, even when local header authentication is in use.
    private static boolean hasProviderBearer(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        return header != null && header.startsWith("Bearer ") && header.substring(7).split("\\.").length == 3;
    }

    private static void problem(HttpServletResponse response, int status) throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.getWriter().write("{\"status\":" + status + ",\"title\":\"Staff access unavailable\",\"detail\":\"Access could not be authorized for this operation.\"}");
    }
}
