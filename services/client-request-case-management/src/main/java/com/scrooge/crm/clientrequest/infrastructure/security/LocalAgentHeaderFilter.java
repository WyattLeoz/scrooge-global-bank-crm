package com.scrooge.crm.clientrequest.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Local development only: trusts the X-Agent-Id header as the signed-in agent. Never active outside the local profile. */
final class LocalAgentHeaderFilter extends OncePerRequestFilter {

    static final String HEADER = "X-Agent-Id";
    private static final Pattern VALID_AGENT_ID = Pattern.compile("[A-Za-z0-9._:-]{1,100}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
        throws ServletException, IOException {
        String agentId = request.getHeader(HEADER);
        if (agentId != null && VALID_AGENT_ID.matcher(agentId).matches()) {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                agentId, null, List.of(new SimpleGrantedAuthority("ROLE_AGENT"))));
        }
        chain.doFilter(request, response);
    }
}