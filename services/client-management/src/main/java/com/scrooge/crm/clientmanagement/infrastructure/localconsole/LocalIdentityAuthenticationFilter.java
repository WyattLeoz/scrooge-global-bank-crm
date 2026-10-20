package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Scenario authentication for the {@code local-console} profile. It resolves the named preset from
 * the {@code X-CRM-Local-Identity} header into an {@link AccessTokenIdentity} carrying the preset's
 * scopes as authorities. The identity is a scenario input, never an authorization decision: the
 * existing LiveUserAuthorizationFilter and mutation rechecks still run afterwards.
 *
 * <p>Missing or unknown presets, and presets declared unauthenticated, fail deterministically with a
 * 401 problem response. This filter is registered only on the local security filter chain.
 */
public final class LocalIdentityAuthenticationFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-CRM-Local-Identity";
    private static final String CLIENT_ID = "local-console";

    private final LocalIdentityCatalog catalog;
    private final SecurityProblemHandler problems;
    private final Clock clock;

    public LocalIdentityAuthenticationFilter(
        LocalIdentityCatalog catalog,
        SecurityProblemHandler problems,
        Clock clock
    ) {
        this.catalog = catalog;
        this.problems = problems;
        this.clock = clock;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String presetId = request.getHeader(HEADER);
        if (presetId == null || presetId.isBlank()) {
            filterChain.doFilter(request, response);
            return;
        }

        LocalIdentityPreset preset = catalog.find(presetId).orElse(null);
        if (preset == null || preset.expectation() == LocalIdentityPreset.Expectation.UNAUTHENTICATED) {
            problems.commence(request, response,
                new BadCredentialsException("Unknown or expired local identity preset"));
            return;
        }

        SecurityContextHolder.getContext().setAuthentication(authentication(preset));
        filterChain.doFilter(request, response);
    }

    private UsernamePasswordAuthenticationToken authentication(LocalIdentityPreset preset) {
        Set<String> scopes = preset.scopes();
        // The subject is the preset's fixed server-owned user id so audit records carry a stable
        // subject rather than the scenario name.
        String subject = preset.userId() == null ? preset.id() : preset.userId().toString();
        AccessTokenIdentity identity = new AccessTokenIdentity(
            subject,
            "local-console",
            Instant.now(clock),
            CLIENT_ID,
            scopes
        );
        var authorities = scopes.stream().map(scope -> new SimpleGrantedAuthority("SCOPE_" + scope)).toList();
        return UsernamePasswordAuthenticationToken.authenticated(identity, null, authorities);
    }
}
