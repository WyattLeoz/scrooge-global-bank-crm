package com.scrooge.crm.clientrequest.infrastructure.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;

import com.scrooge.crm.clientrequest.domain.context.ClientRecordsException;
import com.scrooge.crm.clientrequest.domain.handover.ClientOwnersPort;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerConfiguration;
import com.scrooge.crm.clientrequest.infrastructure.resilience.CircuitBreakerProperties;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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

/** The adapters share Client Management's breaker; open, they fail without a request, as Client Management being down. */
class ClientManagementCircuitBreakerTest {

    private static final int WINDOW = 4;
    private static final UUID CLIENT = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private final CircuitBreakerRegistry breakers = CircuitBreakerConfiguration.registry(
        new CircuitBreakerProperties(WINDOW, WINDOW, 50, Duration.ofMinutes(5), 1));
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final CrmProperties properties = new CrmProperties("https://clients.test");
    private final ClientManagementCredentials credentials = new ClientManagementCredentials("");

    @BeforeEach
    void signedIn() {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", "Bearer agent-token");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void repeatedFailuresOpenTheBreakerAndRecordsAreUnavailableWithoutARequest() {
        var records = new RestClientRecordsAdapter(builder.build(), properties, credentials, breakers);
        server.expect(ExpectedCount.times(WINDOW), requestTo(startsWith("https://clients.test/api/v1/clients/" + CLIENT)))
            .andRespond(withServerError());

        for (int i = 0; i < WINDOW; i++) {
            assertThatThrownBy(() -> records.load(CLIENT, Instant.parse("2026-10-01T00:00:00Z")))
                .isInstanceOfSatisfying(ClientRecordsException.class,
                    e -> assertThat(e.reason()).isEqualTo(ClientRecordsException.Reason.UNAVAILABLE));
        }
        assertThat(breaker().getState()).isEqualTo(CircuitBreaker.State.OPEN);

        // The mock server expects no more requests: the open breaker sends none.
        assertThatThrownBy(() -> records.load(CLIENT, Instant.parse("2026-10-01T00:00:00Z")))
            .isInstanceOfSatisfying(ClientRecordsException.class,
                e -> assertThat(e.reason()).isEqualTo(ClientRecordsException.Reason.UNAVAILABLE));
        server.verify();
    }

    @Test
    void anOpenBreakerNeverReadsAsAClientOwnerOrAVisibleClient() {
        breaker().transitionToOpenState();
        var owners = new RestClientOwnersAdapter(builder.build(), properties, credentials, breakers);
        var directory = new RestClientDirectoryAdapter(builder.build(), properties, credentials, breakers);

        assertThatThrownBy(() -> owners.owners(List.of(CLIENT.toString()))).isInstanceOf(ClientOwnersPort.Unavailable.class);
        assertThatThrownBy(() -> directory.myClient(CLIENT.toString()))
            .isInstanceOf(com.scrooge.crm.clientrequest.domain.mailbox.MailboxException.DirectoryUnavailable.class);
        server.verify();
    }

    private CircuitBreaker breaker() {
        return breakers.circuitBreaker(CircuitBreakerConfiguration.CLIENT_MANAGEMENT);
    }
}
