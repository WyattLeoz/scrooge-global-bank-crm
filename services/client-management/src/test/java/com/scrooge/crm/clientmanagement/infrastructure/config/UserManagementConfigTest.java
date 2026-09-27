package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.OAuth2AuthorizeRequest;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;

class UserManagementConfigTest {

    @Test
    void machineTokenIsApplicationScopedAndCachedUntilRenewal() {
        AtomicInteger tokenRequests = new AtomicInteger();
        var registrations = new InMemoryClientRegistrationRepository(registration());
        UserManagementConfig config = new UserManagementConfig();
        var authorizedClients = config.authorizedClientService(registrations);
        OAuth2AccessTokenResponseClient<OAuth2ClientCredentialsGrantRequest> tokenClient = request -> {
            tokenRequests.incrementAndGet();
            return OAuth2AccessTokenResponse.withToken("synthetic-machine-token")
                .tokenType(OAuth2AccessToken.TokenType.BEARER)
                .expiresIn(300)
                .scopes(Set.of("user-management/authorization.check"))
                .build();
        };
        var manager = config.authorizedClientManager(registrations, authorizedClients, tokenClient);
        OAuth2AuthorizeRequest request = OAuth2AuthorizeRequest.withClientRegistrationId("user-management")
            .principal("client-management-service")
            .build();

        var first = manager.authorize(request);
        var second = manager.authorize(request);

        assertThat(first).isNotNull();
        assertThat(second).isNotNull();
        assertThat(first.getAccessToken().getTokenValue()).isEqualTo("synthetic-machine-token");
        assertThat(second.getAccessToken().getTokenValue()).isEqualTo("synthetic-machine-token");
        assertThat(first.getAccessToken().getExpiresAt()).isAfter(Instant.now());
        assertThat(tokenRequests).hasValue(1);
    }

    private ClientRegistration registration() {
        return ClientRegistration.withRegistrationId("user-management")
            .clientId("client-service-machine")
            .clientSecret("synthetic-test-secret")
            .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
            .tokenUri("https://synthetic-cognito.example/oauth2/token")
            .scope("user-management/authorization.check")
            .build();
    }
}
