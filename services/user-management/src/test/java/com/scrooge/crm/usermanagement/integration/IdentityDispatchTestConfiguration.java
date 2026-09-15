package com.scrooge.crm.usermanagement.integration;

import com.scrooge.crm.usermanagement.domain.InMemoryIdentityProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Replaces the identity provider with {@link InMemoryIdentityProvider} for integration tests.
 *
 * <p>{@link Primary} and differently named, as {@link AuditDispatchTestConfiguration} does for the
 * audit store: the Cognito adapter and its client still exist in the context, but are never
 * injected or called, so no test contacts AWS.
 *
 * <p><b>The provider is fake.</b> Tests using it prove the outbox, dispatcher and settlement
 * against real PostgreSQL, not anything about Cognito.
 */
@TestConfiguration(proxyBeanMethods = false)
class IdentityDispatchTestConfiguration {

    @Bean
    @Primary
    InMemoryIdentityProvider fakeIdentityProvider() {
        return new InMemoryIdentityProvider();
    }
}
