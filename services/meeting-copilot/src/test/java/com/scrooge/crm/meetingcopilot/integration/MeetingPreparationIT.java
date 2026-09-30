package com.scrooge.crm.meetingcopilot.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionDirection;
import com.scrooge.crm.meetingcopilot.domain.transaction.TransactionSummary;
import com.scrooge.crm.meetingcopilot.infrastructure.bank.InMemoryTransactionQueryAdapter;
import com.scrooge.crm.meetingcopilot.infrastructure.crm.InMemoryClientDirectoryAdapter;
import com.scrooge.crm.meetingcopilot.infrastructure.mcp.GmailStubExternalContextAdapter;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The source spec's worked example, end to end, over real HTTP routes
 * against the real schema: Upcoming Meeting -> Gather -> Snapshot -> Chat ->
 * Save as document -> Review -> Save. Only the three external boundaries are
 * stubbed - {@link InMemoryClientDirectoryAdapter}, {@link InMemoryTransactionQueryAdapter}
 * and {@link GmailStubExternalContextAdapter}, named explicitly here so a
 * stubbed connector is never mistaken for evidence of real connector
 * behaviour - everything else is the real Spring context, the real
 * PostgreSQL schema, and the real service chain, including the real
 * (stub-provider) {@code ChatCompletionPort} bean.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(properties = "crm.copilot.gmail.enabled=false")
@AutoConfigureMockMvc
class MeetingPreparationIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private MeetingRepository meetings;

    @Autowired
    private InMemoryClientDirectoryAdapter clientDirectory;

    @Autowired
    private InMemoryTransactionQueryAdapter transactions;

    @Autowired
    private GmailStubExternalContextAdapter externalContext;

    @Test
    void anAgentPreparesForAMeetingFromUpcomingMeetingThroughApprovedDocument() throws Exception {
        Instant now = Instant.now();
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();

        Meeting meeting = meetings.save(Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, now));
        Instant meetingStart = meeting.scheduledStart();

        // CRM context: one relevant note, one outstanding document, one note stale
        // enough (200 days) to fall outside the default 90-day relevance window.
        clientDirectory.seed(clientId, java.util.List.of(
                new ContextCandidate(SourceKind.CRM_NOTE, "note-1", meetingStart.minus(Duration.ofDays(2)),
                        "Client has been asking about increasing their investment allocation."),
                new ContextCandidate(SourceKind.CRM_DOCUMENT_STATUS, "doc-1", meetingStart.minus(Duration.ofDays(1)),
                        "Outstanding document: proof of address not yet received."),
                new ContextCandidate(SourceKind.CRM_NOTE, "note-stale", meetingStart.minus(Duration.ofDays(200)),
                        "Old note from a long-closed inquiry.")));

        // The recent large transfer from the source spec's worked example.
        transactions.seed(clientId, java.util.List.of(new TransactionSummary(
                UUID.randomUUID(), TransactionDirection.DEBIT, new BigDecimal("15000.00"), "SGD",
                meetingStart.minus(Duration.ofDays(1)), "Large outbound transfer")));

        // The upcoming Google Calendar event from the worked example.
        externalContext.seed(clientId, java.util.List.of(new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-1", meetingStart, "Quarterly review confirmed for tomorrow.")));

        // Upcoming Meeting: the agent sees it in their list.
        assertThat(mvc.get().uri("/api/v1/meetings").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[0].id").isEqualTo(meeting.id().toString());

        // Chat: no manual snapshot step first - the copilot decides for itself which
        // tools to call (the stub provider requests all of them on its first round),
        // gathering happens as a side effect, and the reply is grounded in the
        // worked example's two signals.
        var chatResult = mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                .with(user(agentId.toString()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"What should I know before this meeting?\"}")
                .exchange();
        assertThat(chatResult).hasStatusOk().bodyJson().extractingPath("$.role").isEqualTo("ASSISTANT");

        String chatBody = chatResult.getResponse().getContentAsString();
        assertThat(chatBody).contains("Large outbound transfer");
        assertThat(chatBody).contains("Outstanding document");

        // Gather + Snapshot: bounded, excludes the stale note - 4 of 5 seeded records,
        // now everything the conversation has surfaced so far rather than a manually
        // triggered build.
        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.itemCount").isEqualTo(4);

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[*].sourceRef").asList().doesNotContain("note-stale");

        String replyMessageId = com.jayway.jsonpath.JsonPath.read(chatBody, "$.id");

        // Save the reply as a reviewable draft.
        var saveResult = mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages/" + replyMessageId + "/save-as-document")
                .with(user(agentId.toString()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"MEETING_BRIEF\"}")
                .exchange();
        assertThat(saveResult).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("READY_FOR_REVIEW");

        String documentBody = saveResult.getResponse().getContentAsString();
        UUID documentId = UUID.fromString(com.jayway.jsonpath.JsonPath.read(documentBody, "$.id"));

        // Agent reviews: edits the draft.
        assertThat(mvc.patch().uri("/api/v1/documents/" + documentId)
                        .with(user(agentId.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Edited: mention the CPF statement too.\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("READY_FOR_REVIEW");

        // Save the outcome: approve is the only path to APPROVED.
        assertThat(mvc.post().uri("/api/v1/documents/" + documentId + "/approve").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("APPROVED");

        // Traceability: sources trace back to the seeded records.
        assertThat(mvc.get().uri("/api/v1/documents/" + documentId + "/sources").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[*].sourceRef").asList().contains("doc-1");

        // Conversation history: both turns are visible.
        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[*].role").asList().containsExactly("AGENT", "ASSISTANT");

        // A different agent, with no meeting linking them to this client, is denied.
        UUID otherAgentId = UUID.randomUUID();
        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id()).with(user(otherAgentId.toString()))).hasStatus(403);
    }
}
