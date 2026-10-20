package com.scrooge.crm.usermanagement.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

/**
 * RFC 9457 bodies for requests the filter chain refuses, before any controller runs.
 *
 * <p>These failures never reach {@code GlobalExceptionHandler}, so without this they would be
 * bare status codes. The bodies are constant: they never say why a token was rejected, which
 * claim or current-state check failed, or what the token contained, so a 401 cannot be used to
 * probe token validation and a 403 cannot reveal which scope, caller kind or account state a
 * route expects.
 *
 * <p>One deliberate exception: a credential transition names itself, because the caller
 * presenting a valid token for that very account is the only one who can settle the marker and
 * has no other route back in. It still reveals nothing about any other account.
 */
final class SecurityProblemResponses implements AuthenticationEntryPoint, AccessDeniedHandler {

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException authenticationException) throws IOException {
        writeUnauthorized(response);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response,
            AccessDeniedException accessDeniedException) throws IOException {
        writeForbidden(response);
    }

    /** No valid token, or no valid CRM session for it: the user must sign in again. */
    void writeUnauthorized(HttpServletResponse response) throws IOException {
        // RFC 6750: a bearer-protected resource names its scheme, and nothing more here.
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        write(response, HttpStatus.UNAUTHORIZED, "A valid access token and CRM session are required.", null);
    }

    void writeForbidden(HttpServletResponse response) throws IOException {
        write(response, HttpStatus.FORBIDDEN, "The caller is not permitted to use this resource.", null);
    }

    /** The caller's own account is mid credential transition: settling it is the only remedy. */
    void writeCredentialTransitionPending(HttpServletResponse response) throws IOException {
        write(response, HttpStatus.FORBIDDEN, "A credential transition is pending for this account.",
                "credential-transition-active");
    }

    /** The current-state check could not complete. Refused, never allowed on stale permissions. */
    void writeUnavailable(HttpServletResponse response) throws IOException {
        write(response, HttpStatus.SERVICE_UNAVAILABLE, "Authorisation could not be verified. Try again.", null);
    }

    private static void write(HttpServletResponse response, HttpStatus status, String detail, String code)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        // Built from constants only, so no escaping is needed and no request value can reach it.
        response.getWriter().write("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
                + "\",\"status\":" + status.value() + ",\"detail\":\"" + detail + "\""
                + (code == null ? "" : ",\"code\":\"" + code + "\"") + "}");
    }
}
