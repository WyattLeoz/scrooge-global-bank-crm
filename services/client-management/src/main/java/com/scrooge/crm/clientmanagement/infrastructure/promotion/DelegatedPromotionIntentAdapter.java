package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import com.scrooge.crm.clientmanagement.domain.promotion.PromotionIntentPort;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.infrastructure.config.UserManagementProperties;
import com.scrooge.crm.clientmanagement.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpClient;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Uses the same validated Root bearer; neither OAuth credentials nor raw user profiles are requested.
 * The read goes through User Management's breaker: open, it fails at once as 503.
 */
@Component
public class DelegatedPromotionIntentAdapter implements PromotionIntentPort {
    private final RestClient client;
    private final CircuitBreaker breaker;

    @Autowired
    public DelegatedPromotionIntentAdapter(UserManagementProperties properties, CircuitBreakerRegistry breakers) {
        this(client(properties), breakers);
    }

    DelegatedPromotionIntentAdapter(RestClient client, CircuitBreakerRegistry breakers) {
        this.client = client;
        this.breaker = breakers.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT);
    }

    private static RestClient client(UserManagementProperties properties) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(properties.timeout())
                .followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(properties.timeout());
        return RestClient.builder().baseUrl(properties.baseUrl().toString()).requestFactory(factory).build();
    }

    @Override
    public PromotionIntent current(UUID agent) {
        try {
            var attributes = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
            String bearer = attributes.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
            var response = breaker.executeSupplier(() -> client.get()
                    .uri("/api/v1/users/{id}/promotion-transitions/current", agent)
                    .header(HttpHeaders.AUTHORIZATION, bearer).retrieve().body(Current.class));
            if (response == null || response.transition() == null) throw new IllegalArgumentException("No promotion intent");
            return new PromotionIntent(response.targetRole(), response.transition().transitionId(), response.transition().targetUserId(), response.transition().status(), response.transition().transferTargetAgentId(), response.transition().transferOperationId());
        } catch (RuntimeException failure) {
            throw new DependencyUnavailableException("Promotion authorization");
        }
    }
    record Current(String targetRole, Transition transition) {}
    record Transition(UUID transitionId, UUID targetUserId, String status, UUID transferTargetAgentId, UUID transferOperationId) {}
}
