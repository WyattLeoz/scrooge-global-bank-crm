package com.scrooge.crm.usermanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Session deadlines, bound from configuration.
 *
 * <p>Confirmed project settings, not durations specified by the brief, so they
 * are configuration rather than constants. The claim name is here too because
 * it is a contract with the Cognito pre-token-generation trigger and must be
 * changeable without a rebuild.
 *
 * @param inactivityTimeout  time without qualifying user activity before expiry
 * @param absoluteTimeout    ceiling from initial authentication; never extended
 * @param sessionIdClaimName custom access-token claim carrying the session ID.
 *                           Cannot be {@code origin_jti} or {@code jti} — both
 *                           are reserved by Cognito and cannot be overridden.
 */
@ConfigurationProperties("crm.session")
public record SessionProperties(
        Duration inactivityTimeout, Duration absoluteTimeout, String sessionIdClaimName) {

    public SessionProperties {
        if (sessionIdClaimName == null || sessionIdClaimName.isBlank()) {
            throw new IllegalArgumentException("crm.session.session-id-claim-name must be set");
        }
        if ("origin_jti".equals(sessionIdClaimName) || "jti".equals(sessionIdClaimName)) {
            throw new IllegalArgumentException(
                    "session-id-claim-name must not be a reserved Cognito claim: " + sessionIdClaimName);
        }
    }
}
