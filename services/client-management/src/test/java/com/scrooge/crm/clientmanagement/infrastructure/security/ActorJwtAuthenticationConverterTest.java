package com.scrooge.crm.clientmanagement.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class ActorJwtAuthenticationConverterTest {

    private final ActorJwtAuthenticationConverter converter = new ActorJwtAuthenticationConverter();

    @Test
    void trustedClaimsBecomeAuthorizationIdentityAndScopeAuthorities() {
        Jwt jwt = new Jwt(
            "redacted",
            Instant.parse("2026-09-15T00:00:00Z"),
            Instant.parse("2026-09-15T00:05:00Z"),
            Map.of("alg", "RS256"),
            Map.of(
                "sub", "agent-123",
                "origin_jti", "refresh-family-123",
                "auth_time", Instant.parse("2026-09-15T00:00:00Z"),
                "client_id", "frontend-client",
                "scope", "client-management/clients.read client-management/clients.write"
            )
        );

        var authentication = converter.convert(jwt);

        assertThat(authentication).isNotNull();
        assertThat(authentication.getPrincipal()).isEqualTo(new AccessTokenIdentity(
            "agent-123",
            "refresh-family-123",
            Instant.parse("2026-09-15T00:00:00Z"),
            "frontend-client",
            java.util.Set.of("client-management/clients.read", "client-management/clients.write")
        ));
        assertThat(authentication.getAuthorities()).extracting("authority").containsExactlyInAnyOrder(
            "SCOPE_client-management/clients.read",
            "SCOPE_client-management/clients.write"
        );
    }
}
