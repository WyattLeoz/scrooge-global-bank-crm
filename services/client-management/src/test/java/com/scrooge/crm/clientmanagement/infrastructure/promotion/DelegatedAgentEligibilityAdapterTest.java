package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;

import com.scrooge.crm.clientmanagement.domain.promotion.ClientOwnershipTargetIneligibleException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.infrastructure.resilience.CircuitBreakerConfiguration;
import com.scrooge.crm.clientmanagement.infrastructure.resilience.CircuitBreakerProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Transfer eligibility and promotion reads share User Management's breaker and fail closed (503) when it is open. */
class DelegatedAgentEligibilityAdapterTest {

    private static final String USERS = "https://user-management.example.internal/api/v1/users/";
    private static final int WINDOW = 4;

    private final CircuitBreakerRegistry breakers = CircuitBreakerConfiguration.registry(
        new CircuitBreakerProperties(WINDOW, WINDOW, 50, Duration.ofMinutes(5), 1));
    private final RestClient.Builder builder = RestClient.builder().baseUrl("https://user-management.example.internal");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final RestClient client = builder.build();

    @BeforeEach
    void rootBearer() {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer synthetic-root-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clearRequest() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void repeatedFailuresOpenTheBreakerThenEligibilityFailsClosedWithoutACall() {
        var eligibility = new DelegatedAgentEligibilityAdapter(client, breakers);
        server.expect(ExpectedCount.times(WINDOW), requestTo(startsWith(USERS))).andRespond(withServerError());

        for (int i = 0; i < WINDOW; i++) {
            assertThatThrownBy(() -> eligibility.assertEligibleTarget(UUID.randomUUID()))
                .isInstanceOf(DependencyUnavailableException.class);
        }
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // A further request would break the mock server's expectation; the open breaker never sends it.
        assertThatThrownBy(() -> eligibility.assertEligibleTarget(UUID.randomUUID()))
            .isInstanceOf(DependencyUnavailableException.class);
        server.verify();
    }

    @Test
    void notFoundIsAnAnswerAndDoesNotOpenTheBreaker() {
        var eligibility = new DelegatedAgentEligibilityAdapter(client, breakers);
        server.expect(ExpectedCount.times(WINDOW + 1), requestTo(startsWith(USERS))).andRespond(withResourceNotFound());

        for (int i = 0; i <= WINDOW; i++) {
            assertThatThrownBy(() -> eligibility.assertEligibleTarget(UUID.randomUUID()))
                .isInstanceOf(ClientOwnershipTargetIneligibleException.class);
        }
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.CLOSED);
        server.verify();
    }

    @Test
    void promotionIntentFailsClosedWithoutACallWhenTheBreakerIsOpen() {
        var intents = new DelegatedPromotionIntentAdapter(client, breakers);
        breaker().transitionToOpenState();

        assertThatThrownBy(() -> intents.current(UUID.randomUUID())).isInstanceOf(DependencyUnavailableException.class);
        server.verify();
    }

    private CircuitBreaker breaker() {
        return breakers.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT);
    }
}
