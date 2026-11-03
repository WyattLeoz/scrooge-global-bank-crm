package com.scrooge.crm.clientmanagement.infrastructure.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One breaker per dependency, shared by every adapter that calls it. User Management's breaker guards
 * the current-state authorization check and the delegated user reads used to authorize client
 * transfers; when it is open those calls fail at once, and the request ends as 503, never as allowed.
 */
@Configuration
public class CircuitBreakerConfiguration {

    public static final String USER_MANAGEMENT = "user-management";

    @Bean
    CircuitBreakerRegistry circuitBreakerRegistry(CircuitBreakerProperties properties) {
        return registry(properties);
    }

    public static CircuitBreakerRegistry registry(CircuitBreakerProperties properties) {
        return CircuitBreakerRegistry.of(properties.config());
    }
}
