package com.scrooge.crm.transcription.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Only the meeting bot may send audio: its {@code TRANSCRIPTION_SERVICE_TOKEN} as a bearer token. The health check stays
 * open for the load balancer. The service is reachable only inside the VPC as well.
 */
@Component
class BearerTokenFilter extends OncePerRequestFilter {

    private static final String UNAUTHORIZED =
        "{\"error\":{\"message\":\"Send the transcription token as a bearer token\",\"type\":\"invalid_request_error\"}}";

    private final byte[] expected;

    /** The token is checked at startup by the service's settings, which refuse a blank one. */
    BearerTokenFilter(@Value("${notetaker-transcription.token}") String token) {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Set notetaker-transcription.token (TRANSCRIPTION_TOKEN) to the token the bot sends");
        }
        this.expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !MessageDigest.isEqual(expected, header.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(UNAUTHORIZED);
            return;
        }
        chain.doFilter(request, response);
    }
}
