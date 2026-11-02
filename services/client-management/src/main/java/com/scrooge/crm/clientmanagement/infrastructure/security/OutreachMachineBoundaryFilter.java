package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.domain.security.OutreachMachineIdentity;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Confines the Outreach machine identity to {@code POST /internal/v1/client-access-decisions},
 * whatever scopes it is granted. The decision controller then limits it to the outreach actions.
 */
final class OutreachMachineBoundaryFilter extends OncePerRequestFilter {
    private static final String DECISIONS = "/internal/v1/client-access-decisions";
    private final SecurityProblemHandler problems;

    OutreachMachineBoundaryFilter(SecurityProblemHandler problems) {
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        // Other callers, including unauthenticated ones, pass on to the authorization rules and the 401 entry point.
        boolean machine = authentication != null && authentication.getPrincipal() instanceof OutreachMachineIdentity;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        boolean decision = "POST".equals(request.getMethod()) && DECISIONS.equals(path);
        if (machine && !decision) {
            problems.currentUserForbidden(request, response);
            return;
        }
        chain.doFilter(request, response);
    }
}
