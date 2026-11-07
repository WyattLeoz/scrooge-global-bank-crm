package com.scrooge.crm.clientmanagement.infrastructure.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.web.client.HttpClientErrorException;

/**
 * {@code crm.circuit-breakers.*}: one setting for every outbound breaker. A breaker judges the last
 * {@code sliding-window} calls once at least {@code minimum-calls} have been made, opens when
 * {@code failure-rate-percent} of them failed, stays open for {@code open-for}, then lets
 * {@code half-open-calls} probes through. Calls keep their own HTTP timeouts; a timeout is a failure.
 *
 * <p>The defaults judge 100 calls once 50 were made and stay open 5 s. The earlier 20/10/30 s opened
 * on ten slow answers and then refused every request for half a minute: on 7 November a burst of
 * first sign-ins on a just-started User Management made 34 checks time out, and the open breaker
 * turned that into 414 more refusals over the next five seconds of the test. An outage still opens
 * it within 50 calls, and an open breaker still fails closed.
 */
@ConfigurationProperties("crm.circuit-breakers")
public record CircuitBreakerProperties(
    Integer slidingWindow,
    Integer minimumCalls,
    Integer failureRatePercent,
    Duration openFor,
    Integer halfOpenCalls
) {

    public CircuitBreakerProperties {
        slidingWindow = slidingWindow == null ? 100 : slidingWindow;
        minimumCalls = minimumCalls == null ? 50 : minimumCalls;
        failureRatePercent = failureRatePercent == null ? 50 : failureRatePercent;
        openFor = openFor == null ? Duration.ofSeconds(5) : openFor;
        halfOpenCalls = halfOpenCalls == null ? 10 : halfOpenCalls;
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
     * A 4xx answer is the dependency working and saying no, so it never opens the breaker. Every
     * other failure (timeouts, refused connections, 5xx, unreadable answers) counts.
     */
    CircuitBreakerConfig config() {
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
