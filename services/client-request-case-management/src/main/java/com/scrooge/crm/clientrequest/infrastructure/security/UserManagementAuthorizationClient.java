package com.scrooge.crm.clientrequest.infrastructure.security;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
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
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Asks User Management whether a signed-in staff member may act now, through its
 * {@code POST /internal/v1/authorization-checks}, with Case Desk's own client-credentials token
 * (pattern: Engagement &amp; Outreach's {@code IntegrationClients}). The staff member's token stays
 * here: only its subject, refresh family and sign-in time are sent. Nothing is cached but the machine
 * token, which Spring Security reuses until shortly before it expires. The call goes through User
 * Management's circuit breaker: open, it fails at once without a request, and {@link StaffReadGuard}
 * answers 503.
 */
@Component
public class UserManagementAuthorizationClient {

    static final Set<String> STAFF_ROLES = Set.of("AGENT", "ADMIN", "ROOT_ADMIN");
    private static final String REGISTRATION = "user-management";
    private static final String MACHINE_PRINCIPAL = "client-request-case-management";

    private final String users;
    private final ClientRegistration registration;
    private final Duration timeout;
    private final CircuitBreaker breaker;
    private volatile RestClient http;

    @Autowired
    public UserManagementAuthorizationClient(
        @Value("${crm.staff-access.user-management-base-url:${USER_MANAGEMENT_URL:http://localhost:8081}}") String users,
        @Value("${crm.staff-access.user-management.client-id:}") String clientId,
        @Value("${crm.staff-access.user-management.client-secret:}") String clientSecret,
        @Value("${crm.staff-access.user-management.token-uri:}") String tokenUri,
        @Value("${crm.staff-access.user-management.scope:user-management/authorization.check}") String scope,
        CircuitBreakerRegistry breakers) {
        this(users, clientId, clientSecret, tokenUri, scope, Duration.ofSeconds(3),
            breakers.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT));
    }

    UserManagementAuthorizationClient(String users, String clientId, String clientSecret, String tokenUri, String scope,
        Duration timeout, CircuitBreaker breaker) {
        this.users = users.strip().replaceAll("/+$", "");
        this.timeout = timeout;
        this.breaker = breaker;
        this.registration = isBlank(clientId) || isBlank(clientSecret) || isBlank(tokenUri) || isBlank(scope) ? null
            : ClientRegistration.withRegistrationId(REGISTRATION)
                .tokenUri(tokenUri.strip())
                .clientId(clientId.strip())
                .clientSecret(clientSecret)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .scope(scope.strip())
                .build();
    }

    /** Deployed profiles call this at startup, so missing machine credentials stop the service, not each request. */
    void requireConfigured() {
        if (registration == null) {
            throw new IllegalStateException(
                "crm.staff-access.user-management client-id, client-secret, token-uri and scope must be set");
        }
    }

    /**
     * The staff member's live role and User Management id.
     *
     * @throws StaffAccessDenied when User Management answers that this session may not act
     * @throws RuntimeException  for any failure to get an answer, including an open breaker, which the guard
     *                           turns into 503
     */
    Staff check(Jwt token, boolean userInitiated) {
        RestClient client = client();
        Check check = new Check(token.getSubject(), token.getClaimAsString("origin_jti"), token.getClaimAsInstant("auth_time"),
            true, userInitiated);
        // Only getting an answer is guarded: a "no" is User Management working, not a failure.
        Decision decision = breaker.executeSupplier(() -> {
            Decision answer = client.post().uri(users + "/internal/v1/authorization-checks")
                .attributes(clientRegistrationId(REGISTRATION))
                .attributes(principal(MACHINE_PRINCIPAL))
                .body(check)
                .retrieve().body(Decision.class);
            if (answer == null) throw new IllegalStateException("Empty authorization decision");
            return answer;
        });
        if (!decision.granted()) {
            boolean session = decision.denialReason() != null && decision.denialReason().startsWith("SESSION_");
            throw new StaffAccessDenied(session ? 401 : 403);
        }
        if (decision.userId() == null || !"ACTIVE".equals(decision.accountStatus())
            || !STAFF_ROLES.contains(decision.role() == null ? "" : decision.role())) {
            throw new StaffAccessDenied(403);
        }
        return new Staff(decision.role(), decision.userId());
    }

    private RestClient client() {
        RestClient current = http;
        if (current != null) return current;
        if (registration == null) throw new IllegalStateException("User Management machine credentials are not configured");
        synchronized (this) {
            if (http == null) http = build();
            return http;
        }
    }

    private RestClient build() {
        var registrations = new InMemoryClientRegistrationRepository(registration);
        var tokenClient = new RestClientClientCredentialsTokenResponseClient();
        tokenClient.setRestClient(RestClient.builder()
            .requestFactory(requestFactory(timeout))
            .configureMessageConverters(converters -> converters
                .disableDefaults()
                .addCustomConverter(new FormHttpMessageConverter())
                .addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
            .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
            .build());
        var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations,
            new InMemoryOAuth2AuthorizedClientService(registrations));
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder()
            .clientCredentials(configurer -> configurer.accessTokenResponseClient(tokenClient))
            .build());
        var oauth = new OAuth2ClientHttpRequestInterceptor(manager);
        oauth.setPrincipalResolver(new RequestAttributePrincipalResolver());
        return RestClient.builder().requestFactory(requestFactory(timeout)).requestInterceptor(oauth).build();
    }

    private static JdkClientHttpRequestFactory requestFactory(Duration timeout) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
            .connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(timeout);
        return factory;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    record Staff(String role, UUID userId) {}

    /** User Management's answer was "no": 401 when the sign-in session is over, otherwise 403. */
    static final class StaffAccessDenied extends RuntimeException {
        final int status;

        StaffAccessDenied(int status) {
            super(null, null, false, false);
            this.status = status;
        }
    }

    private record Check(String subject, String originJti, Instant authTime, boolean activityEligible, boolean userInitiated) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Decision(boolean granted, UUID userId, String role, String accountStatus, String denialReason) {}
}
