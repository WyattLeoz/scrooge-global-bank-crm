package com.scrooge.crm.meetingcopilot.infrastructure.google;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.context.ContextBudget;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.context.SourceUnavailableException.Reason;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * Mocks two boundaries and says so: the HTTP boundary with {@link MockRestServiceServer} (the real Gmail
 * API is never called in the automated suite) and the Agent's stored connection with a mocked
 * {@link ConnectorConnectionService}. What this proves is the adapter's own behaviour: that it reads with
 * the calling Agent's token and nobody else's, that only the client's own mail comes back (invariant 3),
 * and that every way the source can fail is reported rather than hidden.
 */
class GoogleGmailExternalContextAdapterTest {

    private static final Instant MEETING_START = Instant.parse("2026-01-15T09:00:00Z");
    private static final String CLIENT_EMAIL = "client@example.com";
    private static final UUID AGENT = UUID.randomUUID();
    // format=full: the message body is read, not just Gmail's 200-character snippet.
    private static final String MESSAGE_URL = "https://www.googleapis.com/gmail/v1/users/me/messages/%s?format=full";

    private final ConnectorConnectionService connections = mock(ConnectorConnectionService.class);
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    // The production defaults: 90 days back, 14 days ahead - the same window the Calendar adapter uses.
    private static final ContextBudget BUDGET = new ContextBudget(Duration.ofDays(90), Duration.ofDays(14), 12, 20_000);
    private final GoogleGmailExternalContextAdapter adapter = new GoogleGmailExternalContextAdapter(builder.build(), connections, BUDGET);

    @BeforeEach
    void theAgentHasConnectedGmail() {
        when(connections.hasConnection(AGENT, ConnectorProvider.GMAIL)).thenReturn(true);
        when(connections.accessToken(AGENT, ConnectorProvider.GMAIL)).thenReturn("fake-access-token");
    }

    private void expectMessageList(String... ids) {
        StringBuilder messages = new StringBuilder();
        for (String id : ids) {
            messages.append(messages.isEmpty() ? "" : ",").append("{\"id\":\"").append(id).append("\",\"threadId\":\"t\"}");
        }
        server.expect(requestTo(startsWith("https://www.googleapis.com/gmail/v1/users/me/messages?")))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer fake-access-token"))
                .andRespond(withSuccess("{\"messages\":[" + messages + "],\"resultSizeEstimate\":" + ids.length + "}",
                        MediaType.APPLICATION_JSON));
    }

    private void expectMessage(String id, String json) {
        server.expect(requestTo(MESSAGE_URL.formatted(id)))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer fake-access-token"))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    @Test
    void anAgentWhoHasNotConnectedGmailIsNotOfferedItAndNothingIsRead() {
        UUID stranger = UUID.randomUUID();
        when(connections.hasConnection(stranger, ConnectorProvider.GMAIL)).thenReturn(false);
        when(connections.accessToken(stranger, ConnectorProvider.GMAIL))
                .thenThrow(new SourceUnavailableException(Reason.NOT_CONNECTED, "gmail is not connected"));

        assertThat(adapter.isAvailable(stranger)).isFalse();
        assertThatThrownBy(() -> adapter.gather(stranger, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NOT_CONNECTED));
        server.verify(); // no HTTP call at all
    }

    @Test
    void readsWithTheCallingAgentsOwnTokenAndNeverAnotherAgents() {
        UUID otherAgent = UUID.randomUUID();
        expectMessageList();

        adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        verify(connections).accessToken(AGENT, ConnectorProvider.GMAIL);
        verify(connections, never()).accessToken(eq(otherAgent), any());
        server.verify();
    }

    @Test
    void theSearchWindowIsTheBudgetsLookbackAndLookaheadNotAFixedWeekEitherSide() {
        // Anchor 2026-01-15T09:00Z: 90 days back is 2025-10-17, 14 days ahead is 2026-01-29. With the old +-7 days,
        // Amelia's mail from three weeks before a demo dropped out of the search altogether.
        long after = Instant.parse("2025-10-17T09:00:00Z").getEpochSecond();
        long before = Instant.parse("2026-01-29T09:00:00Z").getEpochSecond();
        server.expect(request -> assertThat(URLDecoder.decode(request.getURI().toString(), StandardCharsets.UTF_8))
                        .contains("after:" + after + " before:" + before)
                        .contains("maxResults=8"))
                .andRespond(withSuccess("{\"messages\":[{\"id\":\"msg-old\",\"threadId\":\"t\"}]}", MediaType.APPLICATION_JSON));
        // 20 days before the anchor: inside the budget's window, outside the old fixed one - and it comes back.
        long twentyDaysBefore = Instant.parse("2025-12-26T09:00:00Z").toEpochMilli();
        expectMessage("msg-old", """
                {"id":"msg-old","threadId":"t","snippet":"Earlier note.","internalDate":"%d",
                 "payload":{"headers":[{"name":"Subject","value":"Earlier"},{"name":"From","value":"client@example.com"}]}}
                """.formatted(twentyDaysBefore));

        List<ContextCandidate> candidates = adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        assertThat(candidates).extracting(ContextCandidate::sourceRef).containsExactly("msg-old");
        server.verify();
    }

    @Test
    void aClientWithoutAUsableAddressGetsNoNetworkCallAndNoCandidates() {
        // Blank, missing, and addresses that could widen the search query itself.
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), "", MEETING_START)).isEmpty();
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), null, MEETING_START)).isEmpty();
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), "client@example.com OR from:boss@bank.test", MEETING_START)).isEmpty();
        assertThat(adapter.gather(AGENT, UUID.randomUUID(), "a@b.test) OR (to:c@d.test", MEETING_START)).isEmpty();
        server.verify();
    }

    @Test
    void mapsTheClientsMessagesToContextCandidatesWithARealPermalink() {
        expectMessageList("msg-1");
        expectMessage("msg-1", """
                {"id":"msg-1","threadId":"thr-1","snippet":"Client asked about rebalancing options.",
                 "internalDate":"1768471200000","labelIds":["INBOX"],"historyId":"12345","sizeEstimate":2048,
                 "payload":{"headers":[{"name":"Subject","value":"Re: Portfolio review"},{"name":"From","value":"client@example.com"}]}}
                """);

        assertThat(adapter.isAvailable(AGENT)).isTrue();
        List<ContextCandidate> candidates = adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        assertThat(candidates).hasSize(1);
        ContextCandidate candidate = candidates.get(0);
        assertThat(candidate.sourceKind()).isEqualTo(SourceKind.GMAIL_THREAD);
        assertThat(candidate.sourceRef()).isEqualTo("msg-1");
        assertThat(candidate.content()).isEqualTo("Re: Portfolio review: Client asked about rebalancing options.");
        assertThat(candidate.occurredAt()).isEqualTo(Instant.ofEpochMilli(1768471200000L));
        // No account label is stored for this Agent here, so the link is the old default-account one, not a failure.
        assertThat(candidate.sourceUrl()).isEqualTo("https://mail.google.com/mail/u/0/#all/msg-1");
        server.verify();
    }

    @Test
    void aMessagesLinkOpensTheAgentsOwnAccountAndTheThreadNotTheBrowsersFirstAccount() {
        when(connections.accountLabel(AGENT, ConnectorProvider.GMAIL)).thenReturn(Optional.of("agent@example.com"));
        expectMessageList("msg-1");
        expectMessage("msg-1", """
                {"id":"msg-1","threadId":"thr-1","snippet":"Client asked about rebalancing options.",
                 "internalDate":"1768471200000",
                 "payload":{"headers":[{"name":"Subject","value":"Re: Portfolio review"},{"name":"From","value":"client@example.com"}]}}
                """);

        List<ContextCandidate> candidates = adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        assertThat(candidates).extracting(ContextCandidate::sourceUrl)
                .containsExactly("https://mail.google.com/mail/?authuser=agent%40example.com#all/thr-1");
        server.verify();
    }

    @Test
    void aMessageWithoutAThreadIdStillGetsALinkInTheAgentsAccountUsingItsOwnId() {
        when(connections.accountLabel(AGENT, ConnectorProvider.GMAIL)).thenReturn(Optional.of("agent@example.com"));
        expectMessageList("msg-1");
        expectMessage("msg-1", """
                {"id":"msg-1","snippet":"No thread id in this payload.","internalDate":"1768471200000",
                 "payload":{"headers":[{"name":"Subject","value":"Hello"},{"name":"To","value":"client@example.com"}]}}
                """);

        assertThat(adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .extracting(ContextCandidate::sourceUrl)
                .containsExactly("https://mail.google.com/mail/?authuser=agent%40example.com#all/msg-1");
    }

    @Test
    void linksNameOnlyTheCallingAgentsAccountNeverAnotherAgents() {
        UUID otherAgent = UUID.randomUUID();
        when(connections.accountLabel(AGENT, ConnectorProvider.GMAIL)).thenReturn(Optional.of("agent@example.com"));
        when(connections.accountLabel(otherAgent, ConnectorProvider.GMAIL)).thenReturn(Optional.of("someone-else@example.com"));
        expectMessageList();

        adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        verify(connections).accountLabel(AGENT, ConnectorProvider.GMAIL);
        verify(connections, never()).accountLabel(eq(otherAgent), any());
    }

    @Test
    void theSearchIsNarrowedToTheClientsAddress() {
        server.expect(request -> assertThat(URLDecoder.decode(request.getURI().toString(), StandardCharsets.UTF_8))
                        .contains("(from:client@example.com OR to:client@example.com OR cc:client@example.com)"))
                .andRespond(withSuccess("{\"resultSizeEstimate\":0}", MediaType.APPLICATION_JSON));

        adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        server.verify();
    }

    @Test
    void aMessageNotSentToOrFromTheClientIsDroppedEvenIfTheSearchReturnedIt() {
        expectMessageList("mine", "someone-elses", "lookalike");
        // Recipient given as "Name <address>" in Cc: still the client's.
        expectMessage("mine", """
                {"id":"mine","snippet":"Hello.","internalDate":"1768471200000",
                 "payload":{"headers":[{"name":"Subject","value":"Hi"},{"name":"From","value":"adviser@bank.test"},
                                       {"name":"Cc","value":"\\"Amelia Tan\\" <CLIENT@example.com>, other@x.test"}]}}
                """);
        // The search is fuzzy: another client's mail can come back, and must not reach the model.
        expectMessage("someone-elses", """
                {"id":"someone-elses","snippet":"Private.","internalDate":"1768471200000",
                 "payload":{"headers":[{"name":"Subject","value":"Other client"},{"name":"To","value":"other@example.org"}]}}
                """);
        // An address that merely CONTAINS the client's is a different person.
        expectMessage("lookalike", """
                {"id":"lookalike","snippet":"Not them.","internalDate":"1768471200000",
                 "payload":{"headers":[{"name":"Subject","value":"Lookalike"},{"name":"From","value":"nclient@example.com"}]}}
                """);

        List<ContextCandidate> candidates = adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);

        assertThat(candidates).extracting(ContextCandidate::sourceRef).containsExactly("mine");
        server.verify();
    }

    @Test
    void messageWithoutInternalDateIsSkipped() {
        expectMessageList("msg-1");
        expectMessage("msg-1", """
                {"id":"msg-1","threadId":"thr-1","snippet":"No date on this one.",
                 "payload":{"headers":[{"name":"From","value":"client@example.com"}]}}
                """);

        assertThat(adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START)).isEmpty();
        server.verify();
    }

    // --- what the Agent and the model read of a message -------------------------------------------

    private static String b64(String text) {
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** One message from the client, with the given Gmail {@code payload} fragment (parts, body) and subject. */
    private ContextCandidate oneMessage(String subject, String snippet, String payloadExtras) {
        expectMessageList("msg-1");
        expectMessage("msg-1", """
                {"id":"msg-1","threadId":"thr-1","snippet":"%s","internalDate":"1768471200000",
                 "payload":{"headers":[{"name":"Subject","value":"%s"},{"name":"From","value":"client@example.com"}]%s}}
                """.formatted(snippet, subject, payloadExtras));
        List<ContextCandidate> candidates = adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START);
        assertThat(candidates).hasSize(1);
        return candidates.get(0);
    }

    @Test
    void aSnippetsHtmlEntitiesAreDecodedBecauseGmailEscapesThem() {
        ContextCandidate candidate = oneMessage("Hi", "I&#39;d like to move SGD 5,000 &amp; review fees.", "");

        assertThat(candidate.content()).isEqualTo("Hi: I'd like to move SGD 5,000 & review fees.").doesNotContain("&#39;");
    }

    @Test
    void thePlainTextBodyIsReadInPlaceOfTheSnippetAndIsNotEntityDecodedBecauseItIsLiteralText() {
        String payload = ",\"mimeType\":\"multipart/alternative\",\"parts\":["
                + "{\"mimeType\":\"text/html\",\"body\":{\"data\":\"" + b64("<p>HTML version</p>") + "\"}},"
                + "{\"mimeType\":\"text/plain\",\"body\":{\"data\":\"" + b64("Hello,\n\n  I'd like 5 &lt; 6 reviewed.\r\nThanks") + "\"}}]";

        ContextCandidate candidate = oneMessage("Hi", "snippet only", payload);

        assertThat(candidate.content()).isEqualTo("Hi: Hello, I'd like 5 &lt; 6 reviewed. Thanks");
    }

    @Test
    void aPlainTextBodyNestedInsideMultipartMixedIsFound() {
        String payload = ",\"mimeType\":\"multipart/mixed\",\"parts\":["
                + "{\"mimeType\":\"multipart/alternative\",\"parts\":["
                + "{\"mimeType\":\"text/plain\",\"body\":{\"data\":\"" + b64("Deep body text") + "\"}}]},"
                + "{\"mimeType\":\"application/pdf\",\"filename\":\"statement.pdf\",\"body\":{\"attachmentId\":\"att-1\",\"size\":99}}]";

        assertThat(oneMessage("Hi", "snippet only", payload).content()).isEqualTo("Hi: Deep body text");
    }

    @Test
    void anHtmlOnlyBodyHasItsMarkupScriptsAndStylesRemovedAndItsEntitiesDecoded() {
        String html = "<html><head><style>p{color:red}</style></head><body><p>Hello &amp; welcome</p>"
                + "<script>alert(1)</script><!-- hidden --><br>See you&nbsp;Monday.</body></html>";
        String payload = ",\"mimeType\":\"text/html\",\"body\":{\"data\":\"" + b64(html) + "\"}";

        ContextCandidate candidate = oneMessage("Hi", "snippet only", payload);

        assertThat(candidate.content()).isEqualTo("Hi: Hello & welcome See you Monday.");
    }

    @Test
    void aLongBodyIsCutAtAWordBoundaryAndMarkedAsShortened() {
        String payload = ",\"mimeType\":\"text/plain\",\"body\":{\"data\":\"" + b64("word ".repeat(1000)) + "\"}";

        String content = oneMessage("Hi", "snippet only", payload).content();

        String body = content.substring("Hi: ".length());
        assertThat(body).hasSizeLessThanOrEqualTo(2001).endsWith("word…");
        assertThat(body.substring(0, body.length() - 1)).as("cut between words, not through one").endsWith("word");
    }

    @Test
    void anOverlongSubjectIsClippedSoItFitsTheTitleColumn() {
        ContextCandidate candidate = oneMessage("long ".repeat(100).strip(), "Short snippet.", "");

        assertThat(candidate.title()).hasSizeLessThanOrEqualTo(255).endsWith("…");
        assertThat(candidate.content()).startsWith(candidate.title() + ": ");
    }

    @Test
    void aBodyThatCannotBeDecodedFallsBackToTheSnippetInsteadOfFailingTheRead() {
        String payload = ",\"mimeType\":\"text/plain\",\"body\":{\"data\":\"!!!not base64!!!\"}";

        assertThat(oneMessage("Hi", "The snippet.", payload).content()).isEqualTo("Hi: The snippet.");
    }

    // --- failure handling: reported as unavailable, never as "no emails" ---------------------------

    @Test
    void aConnectionThatNeedsReconnectingIsReportedAsSuchAndNothingIsRead() {
        when(connections.accessToken(AGENT, ConnectorProvider.GMAIL))
                .thenThrow(new SourceUnavailableException(Reason.NEEDS_REAUTH, "gmail needs reconnecting"));

        assertThatThrownBy(() -> adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.NEEDS_REAUTH));
        server.verify();
    }

    @Test
    void everyWayGoogleCanFailIsAnUnavailableSourceWithAnAgentSafeReason() {
        record Case(org.springframework.test.web.client.ResponseCreator response, Reason reason) {
        }
        for (Case c : List.of(
                new Case(withStatus(HttpStatus.FORBIDDEN), Reason.PERMISSION_MISSING),
                new Case(withStatus(HttpStatus.UNAUTHORIZED), Reason.PERMISSION_MISSING),
                new Case(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("{\"error\":\"secret detail client@example.com\"}"), Reason.PROVIDER_ERROR),
                new Case(withException(new IOException("connect timed out to client@example.com")), Reason.TIMED_OUT))) {
            server.reset();
            server.expect(requestTo(startsWith("https://www.googleapis.com/gmail/v1/users/me/messages?"))).andRespond(c.response());

            assertThatThrownBy(() -> adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                    .as(c.reason().name())
                    .isInstanceOfSatisfying(SourceUnavailableException.class, e -> {
                        assertThat(e.reason()).isEqualTo(c.reason());
                        // The client's address, the token and the provider's body never reach logs or audit events.
                        assertThat(e.getMessage()).doesNotContain("client@example.com").doesNotContain("fake-access-token");
                    });
        }
    }

    @Test
    void aRateLimitIsRetriedOnceAndTheReadThenSucceeds() {
        server.expect(requestTo(startsWith("https://www.googleapis.com/gmail/v1/users/me/messages?")))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));
        expectMessageList("msg-1");
        expectMessage("msg-1", """
                {"id":"msg-1","snippet":"Hello.","internalDate":"1768471200000",
                 "payload":{"headers":[{"name":"Subject","value":"Hi"},{"name":"From","value":"client@example.com"}]}}
                """);

        assertThat(adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START)).hasSize(1);
        server.verify();
    }

    @Test
    void aRateLimitThatPersistsDegradesToRateLimitedInsteadOfHangingTheTurn() {
        server.expect(requestTo(startsWith("https://www.googleapis.com/gmail/v1/users/me/messages?")))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));
        server.expect(requestTo(startsWith("https://www.googleapis.com/gmail/v1/users/me/messages?")))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "0"));

        assertThatThrownBy(() -> adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.RATE_LIMITED));
        server.verify();
    }

    @Test
    void aRetryAfterLongerThanTheCapIsNotWaitedOut() {
        server.expect(requestTo(startsWith("https://www.googleapis.com/gmail/v1/users/me/messages?")))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "120"));

        assertThatThrownBy(() -> adapter.gather(AGENT, UUID.randomUUID(), CLIENT_EMAIL, MEETING_START))
                .isInstanceOfSatisfying(SourceUnavailableException.class, e -> assertThat(e.reason()).isEqualTo(Reason.RATE_LIMITED));
        server.verify(); // exactly one request: it did not sit out two minutes
    }
}
