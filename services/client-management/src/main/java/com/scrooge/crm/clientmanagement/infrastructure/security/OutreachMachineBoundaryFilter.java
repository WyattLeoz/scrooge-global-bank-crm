package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.domain.security.OutreachMachineIdentity;
import com.scrooge.crm.clientmanagement.domain.outreach.OutreachSnapshotService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Limits the new machine identity independently of any scopes accidentally granted to it. */
final class OutreachMachineBoundaryFilter extends OncePerRequestFilter {
    private final SecurityProblemHandler problems;

    OutreachMachineBoundaryFilter(SecurityProblemHandler problems) {
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        // Let the resource-server entry point return 401 for unauthenticated requests.
        if (authentication == null || authentication instanceof
                org.springframework.security.authentication.AnonymousAuthenticationToken) {
            chain.doFilter(request, response);
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String base = "/internal/v1/outreach-client-snapshots";
        String uuid = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}";
        boolean snapshotNamespace = path.equals(base) || path.startsWith(base + "/");
        boolean machine = authentication != null
                && authentication.getPrincipal() instanceof OutreachMachineIdentity;
        boolean capture = "POST".equals(request.getMethod()) && path.equals(base);
        boolean read = "GET".equals(request.getMethod())
                && path.matches(base + "/" + uuid + "(/clients)?");
        boolean decision = "POST".equals(request.getMethod())
                && "/internal/v1/client-access-decisions".equals(path);
        if ((snapshotNamespace && (!machine || !(capture || read)
                    || authentication.getAuthorities().stream().noneMatch(a -> a.getAuthority()
                        .equals("SCOPE_" + OutreachSnapshotService.FACTS_SCOPE))))
                || (machine && !(decision || (snapshotNamespace && (capture || read))))) {
            problems.currentUserForbidden(request, response);
            return;
        }
        chain.doFilter(request, response);
    }
}
