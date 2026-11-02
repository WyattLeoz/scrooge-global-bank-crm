package com.scrooge.crm.clientrequest.infrastructure.security;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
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

/**
 * Live role checks protect mutations independently of hidden frontend controls. Every /api/** request
 * asks User Management again; a decision is never reused, and "could not check" is 503, never a
 * sign-out.
 */
@Component
public class StaffReadGuard {
    static final String ROLE = "crm.trusted-staff-role";
    static final String USER_ID = "crm.trusted-staff-user-id";
    private static final String USER_INITIATED_HEADER = "X-CRM-User-Initiated";
    private final UserManagementAuthorizationClient users;
    private final ObjectProvider<JwtDecoder> decoders;
    public StaffReadGuard(UserManagementAuthorizationClient users, ObjectProvider<JwtDecoder> decoders) {
        this.users = users;
        this.decoders = decoders;
    }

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
                    Jwt token = SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken jwt
                        ? jwt.getToken() : decodeLocalBearer(request);
                    UserManagementAuthorizationClient.Staff staff =
                        users.check(token, "true".equalsIgnoreCase(request.getHeader(USER_INITIATED_HEADER)));
                    String role = staff.role();
                    request.setAttribute(ROLE, role);
                    request.setAttribute(USER_ID, staff.userId());
                    String path = request.getRequestURI().substring(request.getContextPath().length());
                    boolean admin = "ADMIN".equals(role) || "ROOT_ADMIN".equals(role);
                    boolean read = "GET".equals(request.getMethod()) && path.matches("/api/v1/cases(?:/[^/]+(?:/meetings)?)?");
                    // After a client transfer, an admin moves the clients' open cases to their new agents.
                    boolean handover = "POST".equals(request.getMethod()) && path.equals("/api/v1/cases/handovers");
                    if (!"AGENT".equals(role) && !(admin && (read || handover))) {
                        problem(response, 403); return;
                    }
                } catch (UserManagementAuthorizationClient.StaffAccessDenied e) {
                    problem(response, e.status); return;
                } catch (JwtException e) { problem(response, 401); return;
                } catch (RuntimeException e) { problem(response, 503); return; }
                chain.doFilter(request, response);
            }
        };
    }

    // The local profile keeps its explicit fake-Agent header workflow. A real provider bearer there is
    // validated with the same Cognito decoder; without one configured it is 503, never a bypass.
    private Jwt decodeLocalBearer(HttpServletRequest request) {
        JwtDecoder decoder = decoders.getIfAvailable();
        if (decoder == null) throw new IllegalStateException("No Cognito decoder configured");
        return decoder.decode(request.getHeader("Authorization").substring(7));
    }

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
