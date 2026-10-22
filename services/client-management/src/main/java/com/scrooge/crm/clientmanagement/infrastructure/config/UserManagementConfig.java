package com.scrooge.crm.clientmanagement.infrastructure.config;

import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;

@Configuration
public class UserManagementConfig {

    @Bean
    LegalEntityContext legalEntityContext(UserManagementProperties properties) {
        return new LegalEntityContext(properties.legalEntityId());
    }

    @Bean
    OAuth2AuthorizedClientService authorizedClientService(ClientRegistrationRepository registrations) {
        return new InMemoryOAuth2AuthorizedClientService(registrations);
    }

    /**
     * The machine token comes from Cognito's public token endpoint, not User Management, so it does
     * not get User Management's 250 ms budget: a new TLS connection to Cognito alone can take longer,
     * and a failed fetch is not cached, so every protected request failed closed on it. Tokens are
     * reused until they expire, so this wait is rare; User Management calls keep their own timeout.
     */
    @Bean
    OAuth2AccessTokenResponseClient<OAuth2ClientCredentialsGrantRequest> clientCredentialsTokenResponseClient(
        @Value("${crm.user-management.token-timeout:5s}") Duration tokenTimeout
    ) {
        if (tokenTimeout.isZero() || tokenTimeout.isNegative() || tokenTimeout.compareTo(Duration.ofSeconds(30)) > 0) {
            throw new IllegalArgumentException("User Management token timeout must be between 1 ms and 30 s");
        }
        RestClient tokenClient = RestClient.builder()
            .requestFactory(requestFactory(tokenTimeout))
            .configureMessageConverters(converters -> converters
                .disableDefaults()
                .addCustomConverter(new FormHttpMessageConverter())
                .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
            .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
            .build();
        RestClientClientCredentialsTokenResponseClient responseClient =
            new RestClientClientCredentialsTokenResponseClient();
        responseClient.setRestClient(tokenClient);
        return responseClient;
    }

    @Bean
    OAuth2AuthorizedClientManager authorizedClientManager(
        ClientRegistrationRepository registrations,
        OAuth2AuthorizedClientService authorizedClients,
        OAuth2AccessTokenResponseClient<OAuth2ClientCredentialsGrantRequest> tokenResponseClient
    ) {
        OAuth2AuthorizedClientProvider provider = OAuth2AuthorizedClientProviderBuilder.builder()
            .clientCredentials(configurer -> configurer.accessTokenResponseClient(tokenResponseClient))
            .build();
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(provider);
        return manager;
    }

    @Bean
    @Qualifier("userManagementRestClient")
    RestClient userManagementRestClient(
        ObjectProvider<RestClient.Builder> builderProvider,
        OAuth2AuthorizedClientManager authorizedClientManager,
        UserManagementProperties properties
    ) {
        OAuth2ClientHttpRequestInterceptor oauth = new OAuth2ClientHttpRequestInterceptor(authorizedClientManager);
        oauth.setPrincipalResolver(new RequestAttributePrincipalResolver());

        RestClient.Builder builder = builderProvider.getIfAvailable(RestClient::builder);
        return builder.clone()
            .baseUrl(properties.baseUrl().toString())
            .requestFactory(requestFactory(properties.timeout()))
            .requestInterceptor(oauth)
            .build();
    }

    private JdkClientHttpRequestFactory requestFactory(Duration timeout) {
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(timeout)
            .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeout);
        return requestFactory;
    }
}
