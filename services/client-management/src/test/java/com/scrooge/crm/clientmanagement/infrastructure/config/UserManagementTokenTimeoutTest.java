package com.scrooge.crm.clientmanagement.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

/**
 * On dev every Client Management check failed closed with DEPENDENCY_TIMEOUT: the Cognito token
 * fetch shared User Management's 250 ms budget, and a fresh TLS connection to Cognito takes longer.
 */
class UserManagementTokenTimeoutTest {

    private HttpServer cognito;

    @BeforeEach
    void slowTokenEndpoint() throws Exception {
        cognito = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        cognito.createContext("/oauth2/token", exchange -> {
            try {
                Thread.sleep(400);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"access_token\":\"machine-token\",\"token_type\":\"Bearer\",\"expires_in\":3600}"
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        cognito.start();
    }

    @AfterEach
    void stop() {
        cognito.stop(0);
    }

    private OAuth2ClientCredentialsGrantRequest grant() {
        return new OAuth2ClientCredentialsGrantRequest(ClientRegistration.withRegistrationId("user-management")
            .clientId("client-service").clientSecret("secret")
            .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
            .scope("user-management/authorization.check")
            .tokenUri("http://127.0.0.1:" + cognito.getAddress().getPort() + "/oauth2/token")
            .build());
    }

    @Test
    void aTokenEndpointSlowerThanUserManagementsBudgetStillIssuesTheToken() {
        var client = new UserManagementConfig().clientCredentialsTokenResponseClient(Duration.ofSeconds(5));

        assertThat(client.getTokenResponse(grant()).getAccessToken().getTokenValue()).isEqualTo("machine-token");
    }

    @Test
    void theOldSharedBudgetFailsOnTheSameEndpoint() {
        var client = new UserManagementConfig().clientCredentialsTokenResponseClient(Duration.ofMillis(250));

        assertThatThrownBy(() -> client.getTokenResponse(grant())).isInstanceOf(RuntimeException.class);
    }

    @Test
    void anUnboundedOrNegativeTokenTimeoutIsRejected() {
        assertThatThrownBy(() -> new UserManagementConfig().clientCredentialsTokenResponseClient(Duration.ofMinutes(5)))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new UserManagementConfig().clientCredentialsTokenResponseClient(Duration.ZERO))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
