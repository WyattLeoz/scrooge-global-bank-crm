package com.scrooge.crm.engagementoutreach.support;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * A clock a test sets: it stands still at the chosen instant, so "today" and "this week" are
 * fixed. Only the business calendar reads it; token validation keeps real time.
 */
public final class MutableClock extends Clock {

    /** Wednesday 4 November 2026, 10:00 in Singapore. The week began Monday 2 November. */
    public static final Instant WEDNESDAY_10_SGT = Instant.parse("2026-11-04T02:00:00Z");

    private volatile Instant now;

    public MutableClock(Instant start) {
        this.now = start;
    }

    public void set(Instant instant) {
        now = instant;
    }

    @Override
    public Instant instant() {
        return now;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    /** Import to replace the application's clock with one standing at {@link #WEDNESDAY_10_SGT}. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(WEDNESDAY_10_SGT);
        }
    }
}
