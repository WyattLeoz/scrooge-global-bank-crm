package com.scrooge.crm.clientrequest.infrastructure.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One breaker per dependency, shared by every adapter that calls it. Open, a breaker fails the call at
 * once without sending it: an access check then ends as 503, never as allowed, and a model call takes
 * the feature's non-AI path (or 503 where there is none).
 */
@Configuration
public class CircuitBreakerConfiguration {

    public static final String USER_MANAGEMENT = "user-management";
    public static final String CLIENT_MANAGEMENT = "client-management";
    public static final String BEDROCK = "bedrock";

    @Bean
    CircuitBreakerRegistry circuitBreakerRegistry(CircuitBreakerProperties properties) {
        return registry(properties);
    }

    public static CircuitBreakerRegistry registry(CircuitBreakerProperties properties) {
        CircuitBreakerRegistry registry = CircuitBreakerRegistry.of(properties.config());
        registry.circuitBreaker(USER_MANAGEMENT, properties.userManagementConfig());
        return registry;
    }
}
