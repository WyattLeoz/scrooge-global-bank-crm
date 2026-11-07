package com.scrooge.crm.clientmanagement.infrastructure.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class CircuitBreakerPropertiesTest {

    private static CircuitBreaker breaker() {
        return CircuitBreakerConfiguration.registry(CircuitBreakerProperties.defaults()).circuitBreaker("user-management");
    }

    private static void fail(CircuitBreaker breaker, int times) {
        for (int i = 0; i < times; i++) {
            breaker.onError(250, TimeUnit.MILLISECONDS, new java.net.http.HttpTimeoutException("timed out"));
        }
    }

    @Test
    void theDefaultsJudgeAHundredCallsOnceFiftyWereMadeAndReopenAfterFiveSeconds() {
        CircuitBreakerProperties defaults = CircuitBreakerProperties.defaults();

        assertThat(defaults.slidingWindow()).isEqualTo(100);
        assertThat(defaults.minimumCalls()).isEqualTo(50);
        assertThat(defaults.failureRatePercent()).isEqualTo(50);
        assertThat(defaults.openFor()).isEqualTo(Duration.ofSeconds(5));
        assertThat(defaults.halfOpenCalls()).isEqualTo(10);
    }

    @Test
    void aShortRunOfTimeoutsLikeTheStartupBurstDoesNotOpenIt() {
        CircuitBreaker breaker = breaker();

        fail(breaker, 34);

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void anOutageStillOpensItWithinFiftyCalls() {
        CircuitBreaker breaker = breaker();

        fail(breaker, 50);

        assertThat(breaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }
}
