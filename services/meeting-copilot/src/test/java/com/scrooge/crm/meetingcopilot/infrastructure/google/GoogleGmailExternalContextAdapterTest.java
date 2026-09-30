package com.scrooge.crm.meetingcopilot.infrastructure.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.infrastructure.config.GmailProperties;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Mocks the HTTP boundary with {@link MockRestServiceServer}, same pattern
 * as {@link GoogleCalendarExternalContextAdapterTest} - the real Gmail API
 * is never called in the automated suite.
 */
class GoogleGmailExternalContextAdapterTest {

    private static final Instant MEETING_START = Instant.parse("2026-01-15T09:00:00Z");

    @Test
    void disabledMeansNoNetworkCallAndNoCandidates() {
        GmailProperties properties = new GmailProperties(false, "client-id", "client-secret", "refresh-token");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        GoogleGmailExternalContextAdapter adapter = new GoogleGmailExternalContextAdapter(builder, properties);

        List<ContextCandidate> candidates = adapter.gather(UUID.randomUUID(), MEETING_START);

        assertThat(candidates).isEmpty();
        server.verify();
    }

    @Test
    void enabledExchangesTheRefreshTokenAndMapsMessagesToContextCandidates() {
        GmailProperties properties = new GmailProperties(true, "client-id", "client-secret", "refresh-token");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"fake-access-token\"}", MediaType.APPLICATION_JSON));

        server.expect(requestTo(startsWith("https://www.googleapis.com/gmail/v1/users/me/messages?")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer fake-access-token"))
                .andRespond(withSuccess("""
                        {"messages":[{"id":"msg-1","threadId":"thr-1"}],"resultSizeEstimate":1}
                        """, MediaType.APPLICATION_JSON));

        server.expect(requestTo("https://www.googleapis.com/gmail/v1/users/me/messages/msg-1?format=metadata&metadataHeaders=Subject"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer fake-access-token"))
                .andRespond(withSuccess("""
                        {"id":"msg-1","threadId":"thr-1","snippet":"Client asked about rebalancing options.",
                         "internalDate":"1768471200000","labelIds":["INBOX"],"historyId":"12345","sizeEstimate":2048,
                         "payload":{"headers":[{"name":"Subject","value":"Re: Portfolio review"},{"name":"From","value":"client@example.com"}]}}
                        """, MediaType.APPLICATION_JSON));

        GoogleGmailExternalContextAdapter adapter = new GoogleGmailExternalContextAdapter(builder, properties);

        List<ContextCandidate> candidates = adapter.gather(UUID.randomUUID(), MEETING_START);

        assertThat(candidates).hasSize(1);
        ContextCandidate candidate = candidates.get(0);
        assertThat(candidate.sourceKind()).isEqualTo(SourceKind.GMAIL_THREAD);
        assertThat(candidate.sourceRef()).isEqualTo("msg-1");
        assertThat(candidate.content()).isEqualTo("Re: Portfolio review: Client asked about rebalancing options.");
        assertThat(candidate.occurredAt()).isEqualTo(Instant.ofEpochMilli(1768471200000L));

        server.verify();
    }

    @Test
    void messageWithoutInternalDateIsSkipped() {
        GmailProperties properties = new GmailProperties(true, "client-id", "client-secret", "refresh-token");
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        server.expect(requestTo("https://oauth2.googleapis.com/token"))
                .andExpect(method(HttpMethod.POST))
                .andRespond(withSuccess("{\"access_token\":\"fake-access-token\"}", MediaType.APPLICATION_JSON));

        server.expect(requestTo(startsWith("https://www.googleapis.com/gmail/v1/users/me/messages?")))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"messages":[{"id":"msg-1","threadId":"thr-1"}],"resultSizeEstimate":1}
                        """, MediaType.APPLICATION_JSON));

        server.expect(requestTo("https://www.googleapis.com/gmail/v1/users/me/messages/msg-1?format=metadata&metadataHeaders=Subject"))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess("""
                        {"id":"msg-1","threadId":"thr-1","snippet":"No date on this one."}
                        """, MediaType.APPLICATION_JSON));

        GoogleGmailExternalContextAdapter adapter = new GoogleGmailExternalContextAdapter(builder, properties);

        List<ContextCandidate> candidates = adapter.gather(UUID.randomUUID(), MEETING_START);

        assertThat(candidates).isEmpty();
        server.verify();
    }
}
