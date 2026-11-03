package com.scrooge.crm.clientrequest.infrastructure.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.web.client.HttpClientErrorException;

/**
 * {@code crm.client-request.circuit-breakers.*}: one setting for every outbound breaker. A breaker judges the last
 * {@code sliding-window} calls once at least {@code minimum-calls} have been made, opens when
 * {@code failure-rate-percent} of them failed, stays open for {@code open-for}, then lets
 * {@code half-open-calls} probes through. Calls keep their own timeouts (HTTP clients and Bedrock's
 * API call timeout); a timeout is a failure.
 */
@ConfigurationProperties("crm.client-request.circuit-breakers")
public record CircuitBreakerProperties(
    Integer slidingWindow,
    Integer minimumCalls,
    Integer failureRatePercent,
    Duration openFor,
    Integer halfOpenCalls
) {

    public CircuitBreakerProperties {
        slidingWindow = slidingWindow == null ? 20 : slidingWindow;
        minimumCalls = minimumCalls == null ? 10 : minimumCalls;
        failureRatePercent = failureRatePercent == null ? 50 : failureRatePercent;
        openFor = openFor == null ? Duration.ofSeconds(30) : openFor;
        halfOpenCalls = halfOpenCalls == null ? 3 : halfOpenCalls;
        if (slidingWindow < 1 || minimumCalls < 1 || minimumCalls > slidingWindow) {
            throw new IllegalArgumentException("Circuit breaker minimum calls must be between 1 and the sliding window");
        }
        if (failureRatePercent < 1 || failureRatePercent > 100) {
            throw new IllegalArgumentException("Circuit breaker failure rate must be between 1 and 100 percent");
        }
        if (openFor.isZero() || openFor.isNegative() || halfOpenCalls < 1) {
            throw new IllegalArgumentException("Circuit breaker open time and half-open calls must be positive");
        }
    }

    public static CircuitBreakerProperties defaults() {
        return new CircuitBreakerProperties(null, null, null, null, null);
    }

    /**
     * A 4xx answer from User Management or Client Management is the dependency working and saying no,
     * so it never opens the breaker. Every other failure (timeouts, refused connections, 5xx,
     * unreadable answers, any Bedrock error) counts.
     */
    public CircuitBreakerConfig config() {
        return CircuitBreakerConfig.custom()
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED)
            .slidingWindowSize(slidingWindow)
            .minimumNumberOfCalls(minimumCalls)
            .failureRateThreshold(failureRatePercent)
            .waitDurationInOpenState(openFor)
            .permittedNumberOfCallsInHalfOpenState(halfOpenCalls)
            .automaticTransitionFromOpenToHalfOpenEnabled(false)
            .recordException(failure -> !(failure instanceof HttpClientErrorException))
            .build();
    }
}
