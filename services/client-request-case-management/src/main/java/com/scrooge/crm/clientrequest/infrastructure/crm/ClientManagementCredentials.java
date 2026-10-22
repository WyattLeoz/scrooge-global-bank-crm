package com.scrooge.crm.clientrequest.infrastructure.crm;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Optional;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * How calls to Client Management identify the agent: the caller's own bearer token, so Client
 * Management decides what this agent may see. For local testing only, {@code local-identity} names a
 * Client Management {@code local-console} preset to use instead of any token; it is read only by
 * application-local.yml, and a deployed Client Management ignores the header it sends.
 */
@Component
class ClientManagementCredentials {

    static final String LOCAL_IDENTITY_HEADER = "X-CRM-Local-Identity";

    private final String localIdentity;

    ClientManagementCredentials(@Value("${crm.client-request.crm.local-identity:}") String localIdentity) {
        this.localIdentity = localIdentity == null ? "" : localIdentity.strip();
    }

    /** Headers that identify the caller, or empty when there is nothing to identify them with. */
    Optional<Consumer<HttpHeaders>> forCaller() {
        // Set only for local testing, where the frontend's mock sign-in token means nothing to Client Management.
        if (!localIdentity.isEmpty()) {
            return Optional.of(headers -> headers.set(LOCAL_IDENTITY_HEADER, localIdentity));
        }
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            HttpServletRequest request = attributes.getRequest();
            String header = request.getHeader(HttpHeaders.AUTHORIZATION);
            if (header != null && header.startsWith("Bearer ")) {
                return Optional.of(headers -> headers.set(HttpHeaders.AUTHORIZATION, header));
            }
        }
        return Optional.empty();
    }
}
