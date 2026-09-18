package com.scrooge.crm.usermanagement.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * A CRM user's bearer token for slice tests, sent through the production filter chain.
 *
 * <p>Only decoding and the current-state check are stubbed, so a controller receives the
 * {@link Actor} the real filter builds. The {@code jwt()} post-processor cannot be used here: it
 * bypasses the converter, so no Actor would reach {@code @AuthenticationPrincipal}.
 *
 * <p>The client ID matches {@code crm.service-auth.human-client-id} in the test resources.
 */
final class HumanCaller {

    static final String BEARER = "Bearer human-token";
    static final UUID USER_ID = UUID.fromString("33333333-3333-3333-3333-333333333333");
    static final Instant NOW = Instant.parse("2026-09-14T02:00:00Z");
    static final Instant AUTH_TIME = NOW.minusSeconds(60);
    static final SessionIdentity SESSION = new SessionIdentity("user-sub-1", "family-1", AUTH_TIME);

    private HumanCaller() {
    }

    /**
     * Presents the caller's token without stubbing the current-state check - what the onboarding
     * route sees, since the filter skips the check there.
     */
    static SessionIdentity authenticate(JwtDecoder jwtDecoder) {
        when(jwtDecoder.decode("human-token")).thenReturn(Jwt.withTokenValue("decoded")
                .header("alg", "RS256")
                .issuedAt(NOW)
                .expiresAt(NOW.plusSeconds(3600))
                .claim("token_use", "access")
                .claim("client_id", "test-human-client")
                .subject(SESSION.subject())
                .claim("origin_jti", SESSION.originJti())
                .claim("auth_time", AUTH_TIME.getEpochSecond())
                .build());
        return SESSION;
    }

    /** Signs the caller in with {@code role}, returning the Actor a controller should receive. */
    static Actor signIn(JwtDecoder jwtDecoder, AuthorizationCheckService checks, Role role) {
        authenticate(jwtDecoder);
        when(checks.check(any(), any(), any())).thenReturn(AuthorizationDecision.granted(USER_ID, role, AccountStatus.ACTIVE));
        return new Actor(USER_ID, role, SESSION);
    }
}
