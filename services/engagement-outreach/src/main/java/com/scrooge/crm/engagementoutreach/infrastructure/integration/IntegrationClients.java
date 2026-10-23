package com.scrooge.crm.engagementoutreach.infrastructure.integration;

import com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Machine-to-machine HTTP clients for integrated mode: client-credentials tokens from Cognito
 * (pattern: client-management's {@code UserManagementConfig}), one registration per scope, and a
 * JDK client per dependency with its own connect and read timeouts. Lazy: created only when an
 * integrated-mode adapter asks for it, so demo mode needs no credentials.
 */
@Component
@Lazy
public class IntegrationClients {

    public static final String AUTHORIZATION = "user-management";
    public static final String AUDIT = "user-management-audit";
    public static final String CLIENT_FACTS = "client-management-facts";
    public static final String CLIENT_ACCESS = "client-management";
    public static final String MACHINE_PRINCIPAL = "engagement-outreach-service";

    private final IntegrationProperties properties;
    private final java.util.concurrent.ExecutorService factsExecutor = new java.util.concurrent.ThreadPoolExecutor(
            1, 1, 0, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.ArrayBlockingQueue<>(16),
            Thread.ofPlatform().daemon(true).name("snapshot-http-", 0).factory(),
            new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
    private final OAuth2AuthorizedClientManager tokens;
    private final InMemoryOAuth2AuthorizedClientService authorized;

    public IntegrationClients(IntegrationProperties properties) {
        this.properties = properties.requireComplete();
        var registrations = new InMemoryClientRegistrationRepository(
                registration(AUTHORIZATION, properties.authorizationScope()),
                registration(AUDIT, properties.auditScope()),
                registration(CLIENT_ACCESS, properties.clientAccessScope()),
                registration(CLIENT_FACTS, "client-management/outreach-facts.read"));
        RestClientClientCredentialsTokenResponseClient tokenClient = new RestClientClientCredentialsTokenResponseClient();
        tokenClient.setRestClient(RestClient.builder()
                .requestFactory(requestFactory(Duration.ofMillis(500), Duration.ofSeconds(2)))
                .configureMessageConverters(converters -> converters
                        .disableDefaults()
                        .addCustomConverter(new FormHttpMessageConverter())
                        .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build());
        this.authorized = new InMemoryOAuth2AuthorizedClientService(registrations);
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorized);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
                .clientCredentials(configurer -> configurer.accessTokenResponseClient(tokenClient))
                .build());
        this.tokens = manager;
    }

    public void invalidateFactsToken() {
        authorized.removeAuthorizedClient(CLIENT_FACTS, MACHINE_PRINCIPAL);
    }

    public IntegrationProperties properties() {
        return properties;
    }

    public RestClient userManagement(ResiliencePolicy policy) {
        return client(properties.userManagementBaseUrl(), policy);
    }

    public RestClient clientManagement(ResiliencePolicy policy) {
        return client(properties.clientManagementBaseUrl(), policy);
    }

    public RestClient clientFacts() {
        var oauth = new OAuth2ClientHttpRequestInterceptor(tokens);
        oauth.setPrincipalResolver(new RequestAttributePrincipalResolver());
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(500)).followRedirects(HttpClient.Redirect.NEVER)
                .executor(factsExecutor).build());
        factory.setReadTimeout(Duration.ofSeconds(2));
        return RestClient.builder().baseUrl(properties.clientManagementBaseUrl())
                .requestFactory(factory).requestInterceptor(oauth).build();
    }

    @jakarta.annotation.PreDestroy
    public void closeFactsExecutor() { factsExecutor.shutdownNow(); }

    private RestClient client(String baseUrl, ResiliencePolicy policy) {
        OAuth2ClientHttpRequestInterceptor oauth = new OAuth2ClientHttpRequestInterceptor(tokens);
        oauth.setPrincipalResolver(new RequestAttributePrincipalResolver());
        return RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory(policy.connectTimeout(), policy.readTimeout()))
                .requestInterceptor(oauth)
                .build();
    }

    private ClientRegistration registration(String id, String scope) {
        return ClientRegistration.withRegistrationId(id)
                .tokenUri(properties.tokenUri())
                .clientId(properties.clientId())
                .clientSecret(properties.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .scope(scope)
                .build();
    }

    private static JdkClientHttpRequestFactory requestFactory(Duration connect, Duration read) {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(connect).build());
        factory.setReadTimeout(read);
        return factory;
    }
}
