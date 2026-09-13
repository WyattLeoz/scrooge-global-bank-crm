package com.scrooge.crm.usermanagement.integration;

import com.scrooge.crm.usermanagement.domain.InMemoryAuditPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Shared beans for the dispatcher integration tests: a fake final store and a clock the test
 * advances.
 *
 * <p>Both are {@link Primary} and named differently from the application's beans. The
 * application's {@code @ConditionalOnMissingBean} definitions are evaluated before this imported
 * class registers, so the production clock and the DynamoDB adapter still exist alongside them;
 * primary is what makes these the ones injected.
 *
 * <p><b>The final store is fake.</b> These tests prove the journal's claim, retry, recovery and
 * redrive behaviour against real PostgreSQL, not anything about DynamoDB.
 */
@TestConfiguration(proxyBeanMethods = false)
class AuditDispatchTestConfiguration {

    static final Instant START = Instant.parse("2026-09-13T02:00:00Z");

    @Bean
    JwtDecoder jwtDecoder() {
        return token -> {
            throw new UnsupportedOperationException("JWT decoding is outside the audit dispatch tests");
        };
    }

    @Bean
    @Primary
    InMemoryAuditPort fakeAuditPort() {
        return new InMemoryAuditPort();
    }

    @Bean
    @Primary
    AdvancingClock advancingClock() {
        return new AdvancingClock(START);
    }

    /** A clock that stands still until told to move, so "after the claim timeout" is not a real wait. */
    static final class AdvancingClock extends Clock {

        private final AtomicReference<Instant> now;

        AdvancingClock(Instant start) {
            this.now = new AtomicReference<>(start);
        }

        void advance(Duration duration) {
            now.updateAndGet(instant -> instant.plus(duration));
        }

        void reset(Instant instant) {
            now.set(instant);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    }
}
