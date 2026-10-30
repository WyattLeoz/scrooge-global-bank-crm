package com.scrooge.crm.clientrequest.domain.mailbox;

import java.net.URI;
import java.time.Instant;
import java.util.Set;

/** Google's OAuth endpoints for an agent's own Gmail. */
public interface MailboxAuthorizationPort {

    /** False when this deployment has no Google OAuth client; connecting is then switched off. */
    boolean isConfigured();

    /** The scopes a working connection must hold: reading mail and sending replies. */
    Set<String> requiredScopes();

    /** What a handshake connects. Each asks Google for its own permissions and returns to its own callback. */
    enum Purpose { GMAIL, CALENDAR }

    URI authorizationUrl(String state, String codeChallenge, Purpose purpose);

    /** The app page the agent lands on after Google's consent screen. */
    URI landingUrl(boolean connected, Purpose purpose);

    /**
     * @throws MailboxException.Rejected if Google refuses the code or grants no offline access
     * @throws MailboxException.PermissionMissing if the agent unticked a required permission
     */
    Grant exchangeCode(String code, String codeVerifier, Purpose purpose);

    /** @throws MailboxException.Revoked if Google no longer accepts the refresh token */
    Access refresh(String refreshToken);

    void revoke(String refreshToken);

    record Grant(String refreshToken, Set<String> grantedScopes, String emailAddress) {

        @Override
        public String toString() {
            return "Grant[refreshToken=<redacted>, grantedScopes=" + grantedScopes + "]";
        }
    }

    /** {@code rotatedRefreshToken} is null unless Google issued a new refresh token. */
    record Access(String accessToken, Instant expiresAt, String rotatedRefreshToken) {

        @Override
        public String toString() {
            return "Access[<redacted>, expiresAt=" + expiresAt + "]";
        }
    }
}
