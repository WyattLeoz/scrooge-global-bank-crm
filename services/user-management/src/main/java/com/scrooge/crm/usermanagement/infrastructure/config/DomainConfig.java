package com.scrooge.crm.usermanagement.infrastructure.config;

import com.scrooge.crm.usermanagement.domain.SessionPolicy;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires framework-free domain objects into the context.
 *
 * <p>Keeping these here rather than annotating the domain classes is what lets
 * {@link SessionPolicy} stay a plain record with no Spring dependency, so its
 * deadline boundaries can be unit-tested without starting a context.
 */
@Configuration
public class DomainConfig {

    /**
     * A single injected clock, so tests can freeze time at a deadline boundary.
     * Nothing in this service may call {@code Instant.now()} directly.
     */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public SessionPolicy sessionPolicy(SessionProperties properties) {
        return new SessionPolicy(properties.inactivityTimeout(), properties.absoluteTimeout());
    }
}
