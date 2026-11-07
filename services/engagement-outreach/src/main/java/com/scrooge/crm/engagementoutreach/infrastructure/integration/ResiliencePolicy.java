package com.scrooge.crm.engagementoutreach.infrastructure.integration;

import io.github.resilience4j.bulkhead.Bulkhead;
import io.github.resilience4j.bulkhead.BulkheadConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;

/**
 * One dependency's timeouts, circuit breaker and bulkhead. No retries on the request
 * path: the budget is too small, and callers retry idempotently.
 *
 * @param window the breaker judges the last {@code window} calls
 * @param failureRatePercent and opens at this share of failures among them
 * @param openFor how long it stays open before letting probes through
 * @param halfOpenCalls probes allowed while half-open
 * @param maxConcurrent the bulkhead: calls in flight at once; more are rejected immediately
 */
public record ResiliencePolicy(
        String name,
        Duration connectTimeout,
        Duration readTimeout,
        int window,
        int failureRatePercent,
        Duration openFor,
        int halfOpenCalls,
        int maxConcurrent) {

    /**
     * User Management authorization checks, on every request. Judged on 100 calls and open 5 s, as
     * in Client Management: 20 calls and 10 s opened on ten slow answers, and in Client Management on
     * 7 November 2026 a burst of first sign-ins on a just-started User Management made 34 checks time
     * out. An outage still opens it within 100 calls.
     */
    public static ResiliencePolicy userManagementAuthorization() {
        return new ResiliencePolicy("user-management", Duration.ofMillis(100), Duration.ofMillis(250), 100, 50,
                Duration.ofSeconds(5), 10, 50);
    }

    /** Client Management access decisions, on every write. */
    public static ResiliencePolicy clientManagementAccess() {
        return new ResiliencePolicy("client-management", Duration.ofMillis(100), Duration.ofMillis(250), 20, 50,
                Duration.ofSeconds(10), 3, 20);
    }

    /** The Agent's clients for the Follow-ups board, read a page of 100 at a time. */
    public static ResiliencePolicy followUpClients() {
        return new ResiliencePolicy("follow-ups-clients", Duration.ofMillis(200), Duration.ofMillis(1500), 20, 50,
                Duration.ofSeconds(10), 3, 20);
    }

    /** The Agent's note reminders and reminder states for the Follow-ups board. */
    public static ResiliencePolicy followUpReminders() {
        return new ResiliencePolicy("follow-ups-reminders", Duration.ofMillis(200), Duration.ofMillis(1500), 20, 50,
                Duration.ofSeconds(10), 3, 20);
    }

    /** The Agent's open and recently completed cases for the Follow-ups board. */
    public static ResiliencePolicy followUpCases() {
        return new ResiliencePolicy("follow-ups-cases", Duration.ofMillis(200), Duration.ofMillis(1500), 20, 50,
                Duration.ofSeconds(10), 3, 20);
    }

    /** The shared audit store, from the outbox dispatcher (which has its own retry schedule). */
    public static ResiliencePolicy sharedAudit() {
        return new ResiliencePolicy("shared-audit", Duration.ofMillis(500), Duration.ofMillis(1500), 10, 50,
                Duration.ofSeconds(30), 3, 2);
    }

    public CircuitBreaker circuitBreaker() {
        return CircuitBreaker.of(name, CircuitBreakerConfig.custom()
                .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
                .slidingWindowSize(window)
                .minimumNumberOfCalls(window)
                .failureRateThreshold(failureRatePercent)
                .waitDurationInOpenState(openFor)
                .permittedNumberOfCallsInHalfOpenState(halfOpenCalls)
                .automaticTransitionFromOpenToHalfOpenEnabled(false)
                .recordExceptions(DependencyFailure.class)
                .build());
    }

    public Bulkhead bulkhead() {
        return Bulkhead.of(name, BulkheadConfig.custom()
                .maxConcurrentCalls(maxConcurrent)
                .maxWaitDuration(Duration.ZERO)
                .build());
    }
}
