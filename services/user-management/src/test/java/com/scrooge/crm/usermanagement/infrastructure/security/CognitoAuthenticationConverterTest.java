package com.scrooge.crm.usermanagement.infrastructure.security;

import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.HUMAN_CLIENT;
import static com.scrooge.crm.usermanagement.infrastructure.security.ServiceAuthFixtures.INTERNAL_SCOPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

/**
 * How a validated token becomes a human or a service caller. Pure mapping; tokens are built
 * directly rather than signed, because validation is {@code CognitoAccessTokenValidatorTest}'s
 * concern.
 */
class CognitoAuthenticationConverterTest {

    private static final Instant AUTH_TIME = Instant.parse("2026-09-13T01:00:00Z");

    private final CognitoAuthenticationConverter converter =
            new CognitoAuthenticationConverter(ServiceAuthFixtures.properties());

    private static Jwt.Builder token(String clientId) {
        return Jwt.withTokenValue("token-value")
                .header("alg", "RS256")
                .claim("token_use", "access")
                .claim("client_id", clientId);
    }

    private static Jwt humanToken(String scope) {
        return token(HUMAN_CLIENT)
                .subject("user-sub-1")
                .claim("origin_jti", "family-1")
                // Cognito's wire format: epoch seconds.
                .claim("auth_time", AUTH_TIME.getEpochSecond())
                .claim("scope", scope)
                .build();
    }

    @Test
    void aHumanTokenBecomesItsSessionIdentityWithOnlyTheHumanCallerAuthority() {
        AbstractAuthenticationToken caller = converter.convert(humanToken("openid email"));

        assertThat(caller.getPrincipal()).isEqualTo(new SessionIdentity("user-sub-1", "family-1", AUTH_TIME));
        assertThat(caller.getName()).isEqualTo("user-sub-1");
        assertThat(caller.isAuthenticated()).isTrue();
        assertThat(caller.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly(CognitoAuthenticationConverter.HUMAN_CALLER);
    }

    @Test
    void aHumanTokenThatSomehowCarriesTheInternalScopeStillGetsNoScopeAuthority() {
        AbstractAuthenticationToken caller = converter.convert(humanToken("openid " + INTERNAL_SCOPE));

        assertThat(caller.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly(CognitoAuthenticationConverter.HUMAN_CALLER);
    }

    @Test
    void aMachineTokenBecomesItsCallingServiceWithItsScopes() {
        AbstractAuthenticationToken caller = converter.convert(token(ServiceAuthFixtures.ACCOUNT_SERVICE_CLIENT)
                .subject(ServiceAuthFixtures.ACCOUNT_SERVICE_CLIENT)
                .claim("scope", INTERNAL_SCOPE)
                .build());

        assertThat(caller.getPrincipal()).isEqualTo(CallingService.ACCOUNT_SERVICE);
        assertThat(caller.getName()).isEqualTo("ACCOUNT_SERVICE");
        assertThat(caller.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder(CognitoAuthenticationConverter.SERVICE_CALLER, "SCOPE_" + INTERNAL_SCOPE);
    }

    @Test
    void eachConfiguredMachineClientMapsToItsOwnService() {
        for (Map.Entry<CallingService, String> client : ServiceAuthFixtures.machineClients().entrySet()) {
            Jwt machineToken = token(client.getValue()).subject(client.getValue()).claim("scope", INTERNAL_SCOPE).build();

            assertThat(converter.convert(machineToken).getPrincipal()).isEqualTo(client.getKey());
        }
    }

    @Test
    void aMachineTokenWithoutScopesHasOnlyTheServiceCallerAuthority() {
        AbstractAuthenticationToken caller = converter.convert(
                token(ServiceAuthFixtures.CLIENT_SERVICE_CLIENT).subject("machine").build());

        assertThat(caller.getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactly(CognitoAuthenticationConverter.SERVICE_CALLER);
    }

    @Test
    void anUnrecognisedClientIsAnInvalidToken() {
        assertThatThrownBy(() -> converter.convert(token("some-other-client").subject("x").build()))
                .isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void aHumanTokenWithUnusableSessionClaimsIsAnInvalidTokenRatherThanAServerError() {
        Jwt missingFamily = token(HUMAN_CLIENT).subject("user-sub-1").claim("auth_time", AUTH_TIME.getEpochSecond()).build();

        assertThatThrownBy(() -> converter.convert(missingFamily)).isInstanceOf(InvalidBearerTokenException.class);
    }
}
