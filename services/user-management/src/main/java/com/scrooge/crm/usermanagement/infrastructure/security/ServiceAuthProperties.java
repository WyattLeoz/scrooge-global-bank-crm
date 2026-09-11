package com.scrooge.crm.usermanagement.infrastructure.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Service-to-service authentication settings.
 *
 * <p><b>Proposed resolution to an open decision.</b> The specification records
 * that service-to-service authentication for the authorisation-check endpoint
 * is not yet selected, only that it must not be satisfied by forwarding an end
 * user's token. This implements the Cognito-native answer: consuming services
 * obtain their own machine-to-machine token through the client-credentials
 * grant against a dedicated resource server, and present a scope no end-user
 * token ever carries. Confirm before treating it as settled.
 *
 * @param internalScope scope required on {@code /internal/**}. Written without
 *                      the {@code SCOPE_} prefix Spring Security adds when it
 *                      maps scopes to authorities.
 */
@ConfigurationProperties("crm.service-auth")
public record ServiceAuthProperties(String internalScope) {

    public ServiceAuthProperties {
        if (internalScope == null || internalScope.isBlank()) {
            throw new IllegalArgumentException("crm.service-auth.internal-scope must be set");
        }
        if (internalScope.startsWith("SCOPE_")) {
            throw new IllegalArgumentException(
                    "configure the bare scope; Spring Security adds the SCOPE_ prefix: " + internalScope);
        }
    }
}
