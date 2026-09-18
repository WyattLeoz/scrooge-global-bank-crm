package com.scrooge.crm.usermanagement.infrastructure.config;

import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeCodes;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;
import com.scrooge.crm.usermanagement.domain.VerificationSecretPort;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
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
     *
     * <p>{@link ConditionalOnMissingBean} does <b>not</b> let an imported test configuration
     * replace this bean: the condition is evaluated while the application's own configuration
     * is parsed, before a test's {@code @Import} registers anything, so both clocks would exist.
     * An integration test that has to <em>advance</em> time - a stale audit claim only becomes
     * reclaimable after the claim timeout elapses - supplies a differently named
     * {@code @Primary} clock instead, as {@code AuditDispatchTestConfiguration} does.
     */
    @Bean
    @ConditionalOnMissingBean(Clock.class)
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public SessionPolicy sessionPolicy(SessionProperties properties) {
        return new SessionPolicy(properties.inactivityTimeout(), properties.absoluteTimeout());
    }

    /** Stateless and configuration-free; a bean only so services receive it by injection. */
    @Bean
    public UserPermissionPolicy userPermissionPolicy() {
        return new UserPermissionPolicy();
    }

    @Bean
    public EmailChangeCodes emailChangeCodes(VerificationSecretPort secrets) {
        return new EmailChangeCodes(secrets);
    }

    /**
     * The audit dispatcher's retry and claim rules.
     *
     * <p>Derived from configuration rather than {@link AuditDispatchPolicy#defaults()}, so the
     * attempt budget an operator sees in {@code application.yml} is the one actually in force.
     * {@link AuditProperties} rejects a budget that disagrees with the confirmed decision.
     */
    @Bean
    public AuditDispatchPolicy auditDispatchPolicy(AuditProperties properties) {
        return properties.dispatchPolicy();
    }

    /** The identity-command dispatcher's backoff, alert and claim rules, from {@link IdentityProperties}. */
    @Bean
    public IdentityCommandPolicy identityCommandPolicy(IdentityProperties properties) {
        return properties.identityCommandPolicy();
    }
}
