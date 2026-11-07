package com.scrooge.crm.clientrequest.infrastructure.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class CircuitBreakerConfigurationTest {

    private final CircuitBreakerRegistry registry =
        CircuitBreakerConfiguration.registry(CircuitBreakerProperties.defaults());

    private static void fail(CircuitBreaker breaker, int times) {
        for (int i = 0; i < times; i++) {
            breaker.onError(250, TimeUnit.MILLISECONDS, new java.net.http.HttpTimeoutException("timed out"));
        }
    }

    @Test
    void userManagementJudgesAHundredCallsOnceFiftyWereMadeAndReopensAfterFiveSeconds() {
        var config = registry.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT).getCircuitBreakerConfig();

        assertThat(config.getSlidingWindowSize()).isEqualTo(100);
        assertThat(config.getMinimumNumberOfCalls()).isEqualTo(50);
        assertThat(config.getFailureRateThreshold()).isEqualTo(50f);
        assertThat(config.getWaitIntervalFunctionInOpenState().apply(1)).isEqualTo(Duration.ofSeconds(5).toMillis());
        assertThat(config.getPermittedNumberOfCallsInHalfOpenState()).isEqualTo(10);
    }

    @Test
    void aShortRunOfUserManagementTimeoutsDoesNotOpenItButAnOutageDoes() {
        CircuitBreaker userManagement = registry.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT);

        fail(userManagement, 34);
        assertThat(userManagement.getState()).isEqualTo(CircuitBreaker.State.CLOSED);

        fail(userManagement, 16);
        assertThat(userManagement.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }

    @Test
    void theOtherDependenciesKeepTheSharedSetting() {
        CircuitBreaker bedrock = registry.circuitBreaker(CircuitBreakerConfiguration.BEDROCK);

        fail(bedrock, 10);

        assertThat(bedrock.getState()).isEqualTo(CircuitBreaker.State.OPEN);
    }
}
