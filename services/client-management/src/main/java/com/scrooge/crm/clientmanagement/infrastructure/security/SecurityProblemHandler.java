package com.scrooge.crm.clientmanagement.infrastructure.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public final class SecurityProblemHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private static final String TYPE_ROOT = "https://api.scrooge.example/problems/";
    private static final String CORRELATION_HEADER = "X-Correlation-ID";
    private final ObjectMapper objectMapper;

    public SecurityProblemHandler(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void commence(
        HttpServletRequest request,
        HttpServletResponse response,
        AuthenticationException exception
    ) throws IOException, ServletException {
        write(request, response, HttpStatus.UNAUTHORIZED, "authentication-required", "A valid access token is required");
    }

    @Override
    public void handle(
        HttpServletRequest request,
        HttpServletResponse response,
        AccessDeniedException exception
    ) throws IOException, ServletException {
        write(request, response, HttpStatus.FORBIDDEN, "insufficient-scope", "The access token lacks a required scope");
    }

    void currentSessionRejected(HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(request, response, HttpStatus.UNAUTHORIZED, "session-not-authorized", "The current session is not authorized");
    }

    void currentUserForbidden(HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(request, response, HttpStatus.FORBIDDEN, "operation-forbidden", "The operation is not permitted");
    }

    void authorizationDependencyUnavailable(HttpServletRequest request, HttpServletResponse response) throws IOException {
        write(
            request,
            response,
            HttpStatus.SERVICE_UNAVAILABLE,
            "dependency-unavailable",
            "A required dependency is unavailable"
        );
    }

    private void write(
        HttpServletRequest request,
        HttpServletResponse response,
        HttpStatus status,
        String code,
        String detail
    ) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(TYPE_ROOT + code));
        problem.setTitle(status.getReasonPhrase());
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("code", code);
        problem.setProperty("correlationId", correlationId(response));
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private String correlationId(HttpServletResponse response) {
        String value = response.getHeader(CORRELATION_HEADER);
        return value == null || value.isBlank() ? "unavailable" : value;
    }
}
