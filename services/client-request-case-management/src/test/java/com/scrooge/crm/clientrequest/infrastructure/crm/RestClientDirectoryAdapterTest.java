package com.scrooge.crm.clientrequest.infrastructure.crm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.clientrequest.domain.ClientContact;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxException;
import com.scrooge.crm.clientrequest.infrastructure.config.CrmProperties;
import java.net.SocketTimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Response bodies copy the field names of Client Management's ClientPageResponse, ClientResponse and Problem. */
@ExtendWith(OutputCaptureExtension.class)
class RestClientDirectoryAdapterTest {

    static final String CLIENTS = "https://clients.test/api/v1/clients";
    static final String CLIENT = "11111111-1111-4111-8111-111111111111";
    static final String TOKEN = "Bearer agent-token";

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    final RestClientDirectoryAdapter adapter = new RestClientDirectoryAdapter(builder.build(),
        new CrmProperties("https://clients.test"), new ClientManagementCredentials(""), io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry.ofDefaults());

    @AfterEach
    void clear() {
        RequestContextHolder.resetRequestAttributes();
    }

    static void signedIn() {
        var request = new MockHttpServletRequest();
        request.addHeader("Authorization", TOKEN);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
    }

    static String client(String id, String email) {
        return """
            {"clientId":"%s","legalEntityId":"sg","owningAgentId":"a1","firstName":"Priya","lastName":"Nair",
             "dateOfBirth":"1990-01-15","gender":"Female","email":%s,"phoneNumber":"+6591234567",
             "address":"8 Sengkang East Way","city":"Singapore","state":"Singapore","country":"Singapore",
             "postalCode":"548595","lifecycle":"ACTIVE","verificationStatus":"APPROVED","recordVersion":0,
             "verifiedProfileVersion":0,"createdAt":"2024-01-02T03:04:05Z","updatedAt":"2026-10-01T00:00:00Z"}"""
            .formatted(id, email == null ? "null" : "\"" + email + "\"");
    }

    static String page(int page, int totalPages, String... clients) {
        return """
            {"items":[%s],"page":{"page":%d,"size":100,"totalElements":101,"totalPages":%d,"hasNext":%s,"hasPrevious":%s}}"""
            .formatted(String.join(",", clients), page, totalPages, page + 1 < totalPages, page > 0);
    }

    /** What Client Management answers when User Management does not confirm the caller in time. */
    static String authorizationUnavailable() {
        return """
            {"type":"https://api.scrooge.example/problems/dependency-unavailable","title":"Service Unavailable","status":503,
             "detail":"A required dependency is unavailable","instance":"/api/v1/clients","code":"dependency-unavailable",
             "correlationId":"5f667740-a3c1-4c6e-9d0f-2b1a7e3c8d44"}""";
    }

    @Test
    void readsEveryPageOfTheAgentsClientsAsTheAgent() {
        signedIn();
        server.expect(requestTo(CLIENTS + "?page=0&size=100")).andExpect(header("Authorization", TOKEN))
            .andExpect(header("X-CRM-User-Initiated", "true"))
            .andRespond(withSuccess(page(0, 2, client(CLIENT, " Priya.Nair@Example.com "), client("c2", null)), MediaType.APPLICATION_JSON));
        server.expect(requestTo(CLIENTS + "?page=1&size=100"))
            .andRespond(withSuccess(page(1, 2, client("c3", "tan@example.com")), MediaType.APPLICATION_JSON));

        assertThat(adapter.myClients()).containsExactly(
            new ClientContact(CLIENT, "Priya Nair", "priya.nair@example.com"), new ClientContact("c3", "Priya Nair", "tan@example.com"));
        server.verify();
    }

    @Test
    void clientManagementRefusingForWantOfAnAuthorizationAnswerIsLoggedByItsStatusAlone(CapturedOutput output) {
        signedIn();
        server.expect(requestTo(CLIENTS + "?page=0&size=100"))
            .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body(authorizationUnavailable()));

        assertThatThrownBy(adapter::myClients).isInstanceOf(MailboxException.DirectoryUnavailable.class)
            .hasMessage("Client Management answered 503");
        assertThat(output).contains("Could not read the agent's clients from Client Management: it answered 503")
            .doesNotContain("agent-token");
    }

    @Test
    void aClientManagementThatDoesNotAnswerIsLoggedByTheKindOfFailure(CapturedOutput output) {
        signedIn();
        server.expect(requestTo(CLIENTS + "?page=0&size=100")).andRespond(withException(new SocketTimeoutException("Read timed out")));

        assertThatThrownBy(adapter::myClients).isInstanceOf(MailboxException.DirectoryUnavailable.class)
            .hasMessage("Client Management could not be reached");
        assertThat(output).contains("Could not read the agent's clients from Client Management: SocketTimeoutException");
    }

    @Test
    void aRequestWithoutATokenIsLoggedAndNeverSent(CapturedOutput output) {
        assertThatThrownBy(adapter::myClients).isInstanceOf(MailboxException.DirectoryUnavailable.class);
        assertThat(output).contains("Could not read the agent's clients from Client Management: the request carries no access token");
        server.verify();
    }

    @Test
    void aClientTheAgentMayNotSeeIsAbsentButAFailureIsLogged(CapturedOutput output) {
        signedIn();
        server.expect(requestTo(CLIENTS + "/" + CLIENT)).andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(CLIENTS + "/" + CLIENT)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));

        assertThat(adapter.myClient(CLIENT)).isEmpty();
        assertThat(output).doesNotContain("Could not read");
        assertThatThrownBy(() -> adapter.myClient(CLIENT)).isInstanceOf(MailboxException.DirectoryUnavailable.class);
        assertThat(output).contains("Could not read one of the agent's clients from Client Management: it answered 503")
            .doesNotContain(CLIENT);
    }
}
