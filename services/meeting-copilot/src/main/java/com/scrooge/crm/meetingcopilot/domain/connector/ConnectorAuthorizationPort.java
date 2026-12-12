package com.scrooge.crm.meetingcopilot.domain.connector;

import java.net.URI;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/**
 * Everything this module needs from a provider's OAuth server (Google): where to send the Agent,
 * how to turn the returned code into a refresh token, how to mint a short-lived access token from it, and
 * how to revoke it. A port because it crosses a process boundary, and so a deployment (or a test) can
 * substitute the provider's endpoints without touching the connection logic.
 */
public interface ConnectorAuthorizationPort {

    /** False when this deployment has no OAuth client registered for the provider: it cannot be connected here. */
    boolean isConfigured(ConnectorProvider provider);

    /** Where to send the Agent's browser. {@code codeChallenge} is the PKCE S256 challenge for the verifier kept server-side. */
    URI authorizationUrl(ConnectorProvider provider, String state, String codeChallenge);

    /**
     * @throws ConnectorException.RejectedException if the provider refuses the code, or grants no offline access
     * @throws ConnectorException.PermissionMissingException if the Agent withheld a permission the connector needs
     * @throws com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException if the provider cannot be reached
     */
    TokenGrant exchangeCode(ConnectorProvider provider, String code, String codeVerifier);

    /**
     * @throws ConnectorException.RevokedException if the provider says the refresh token is no longer valid
     * @throws com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException for rate limits, timeouts and provider errors
     */
    RefreshedAccess refresh(ConnectorProvider provider, String refreshToken);

    /** Best-effort revocation at the provider; throws if it could not be confirmed. */
    void revoke(ConnectorProvider provider, String refreshToken);

    /** The result of a successful code exchange. {@code accountLabel} is nullable: a best-effort "connected as". */
    record TokenGrant(String refreshToken, Set<String> grantedScopes, String accountLabel) {

        public TokenGrant {
            Objects.requireNonNull(refreshToken, "refreshToken");
            grantedScopes = Set.copyOf(Objects.requireNonNull(grantedScopes, "grantedScopes"));
        }

        @Override
        public String toString() {
            return "TokenGrant[refreshToken=<redacted>, grantedScopes=" + grantedScopes + "]";
        }
    }

    /** A fresh access token. {@code rotatedRefreshToken} is nullable: set only when the provider replaced the refresh token. */
    record RefreshedAccess(String accessToken, Instant expiresAt, String rotatedRefreshToken) {

        public RefreshedAccess {
            Objects.requireNonNull(accessToken, "accessToken");
            Objects.requireNonNull(expiresAt, "expiresAt");
        }

        @Override
        public String toString() {
            return "RefreshedAccess[accessToken=<redacted>, expiresAt=" + expiresAt + "]";
        }
    }
}
