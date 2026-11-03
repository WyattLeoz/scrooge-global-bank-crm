package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import com.scrooge.crm.clientmanagement.domain.promotion.AgentEligibilityPort;
import com.scrooge.crm.clientmanagement.domain.promotion.ClientOwnershipTargetIneligibleException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.infrastructure.config.UserManagementProperties;
import com.scrooge.crm.clientmanagement.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpClient;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Uses the forwarded Root bearer to read the target's current role and status; never trusts a payload.
 * The read goes through User Management's breaker: open, it fails at once as 503, never as eligible.
 */
@Component
public class DelegatedAgentEligibilityAdapter implements AgentEligibilityPort {

    private final RestClient client;
    private final CircuitBreaker breaker;

    @Autowired
    public DelegatedAgentEligibilityAdapter(UserManagementProperties properties, CircuitBreakerRegistry breakers) {
        this(client(properties), breakers);
    }

    DelegatedAgentEligibilityAdapter(RestClient client, CircuitBreakerRegistry breakers) {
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
    public void assertEligibleTarget(UUID targetUserId) {
        Optional<User> target;
        try {
            var attributes = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
            String bearer = attributes.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
            target = breaker.executeSupplier(() -> read(targetUserId, bearer));
        } catch (RuntimeException failure) {
            throw new DependencyUnavailableException("User Management");
        }
        User user = target.orElseThrow(ClientOwnershipTargetIneligibleException::new);
        if (!"AGENT".equals(user.role()) || !"ACTIVE".equals(user.status())) {
            throw new ClientOwnershipTargetIneligibleException();
        }
    }

    /** Not found is an answer (the target is not eligible), so it does not count against the breaker. */
    private Optional<User> read(UUID targetUserId, String bearer) {
        try {
            return Optional.ofNullable(client.get().uri("/api/v1/users/{id}", targetUserId)
                    .header(HttpHeaders.AUTHORIZATION, bearer).retrieve().body(User.class));
        } catch (HttpClientErrorException.NotFound notFound) {
            return Optional.empty();
        }
    }

    record User(String role, String status) {}
}
