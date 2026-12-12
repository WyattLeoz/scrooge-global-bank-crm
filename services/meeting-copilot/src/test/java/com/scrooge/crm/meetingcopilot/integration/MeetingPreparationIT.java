package com.scrooge.crm.meetingcopilot.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.jayway.jsonpath.JsonPath;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEvent;
import com.scrooge.crm.meetingcopilot.domain.audit.CopilotEventRepository;
import com.scrooge.crm.meetingcopilot.domain.context.ClientContact;
import com.scrooge.crm.meetingcopilot.domain.context.ContextCandidate;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingRepository;
import com.scrooge.crm.meetingcopilot.support.FakeAgentClientAccess;
import com.scrooge.crm.meetingcopilot.support.FakeCalendar;
import com.scrooge.crm.meetingcopilot.support.FakeClientDirectory;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The source spec's worked example end to end, over real HTTP routes against
 * the real schema. Only the external boundaries are faked, and they are named
 * for what they are - {@link FakeAgentClientAccess} (client-management's
 * ownership check), {@link FakeClientDirectory} (its profile data),
 * {@link FakeCalendar} (Google Calendar) and the test-source stub
 * {@code ChatCompletionPort} - so none of this is ever read as evidence of
 * real connector behaviour; that lives in the adapter tests against mocked
 * HTTP. Everything else is the real Spring context, the real PostgreSQL
 * schema (including V7) and the real service chain.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest
@AutoConfigureMockMvc
class MeetingPreparationIT {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    private static final ClientContact CONTACT = new ClientContact("Amelia Tan", "amelia.tan@example.test");

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private MeetingRepository meetings;

    @Autowired
    private FakeAgentClientAccess access;

    @Autowired
    private FakeClientDirectory clientDirectory;

    @Autowired
    private FakeCalendar calendar;

    @Autowired
    private CopilotEventRepository events;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void anAgentPreparesForAMeetingFromUpcomingMeetingThroughApprovedDocument() throws Exception {
        Instant now = Instant.now();
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        access.assign(agentId, clientId);

        Meeting meeting = meetings.save(Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, now));
        Instant meetingStart = meeting.scheduledStart();

        // CRM context: one relevant note, one outstanding document, one note stale
        // enough (200 days) to fall outside the default 90-day relevance window.
        clientDirectory.seed(clientId, CONTACT, List.of(
                new ContextCandidate(SourceKind.CRM_NOTE, "note-1", meetingStart.minus(Duration.ofDays(2)),
                        "Client has been asking about increasing their investment allocation."),
                new ContextCandidate(SourceKind.CRM_DOCUMENT_STATUS, "doc-1", meetingStart.minus(Duration.ofDays(1)),
                        "Outstanding document: proof of address not yet received."),
                new ContextCandidate(SourceKind.CRM_NOTE, "note-stale", meetingStart.minus(Duration.ofDays(200)),
                        "Old note from a long-closed inquiry.")));

        // The upcoming Google Calendar event from the worked example.
        calendar.seed(clientId, List.of(new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-1", meetingStart, "Quarterly review confirmed for tomorrow.")));

        // Upcoming Meeting: the agent sees it in their list.
        assertThat(mvc.get().uri("/api/v1/meetings").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[0].id").isEqualTo(meeting.id().toString());

        // Chat: no manual snapshot step first - the copilot decides for itself which
        // tools to call (the stub provider requests all of those offered on its first
        // round), gathering happens as a side effect, and the reply is grounded in
        // the seeded records.
        var chatResult = mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/conversation/messages")
                .with(user(agentId.toString()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"What should I know before this meeting?\"}")
                .exchange();
        assertThat(chatResult).hasStatusOk().bodyJson().extractingPath("$.role").isEqualTo("ASSISTANT");

        String chatBody = chatResult.getResponse().getContentAsString();
        assertThat(chatBody).contains("Outstanding document");
        assertThat(chatBody).contains("Quarterly review confirmed for tomorrow.");

        // Gather + Snapshot: bounded, excludes the stale note - 3 of the 4 seeded records.
        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.itemCount").isEqualTo(3);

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

        // A different agent, with no assignment to this client, is denied.
        UUID otherAgentId = UUID.randomUUID();
        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id()).with(user(otherAgentId.toString()))).hasStatus(403);
    }

    @Test
    void anAgentOpensPrepForAClientWithNoScheduledMeetingAndChatsAboutThem() throws Exception {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        access.assign(agentId, clientId);
        clientDirectory.seed(clientId, CONTACT, List.of(
                new ContextCandidate(SourceKind.CRM_PROFILE, "client/1", Instant.now(), "Client Amelia Tan. Relationship status: ACTIVE.")));

        // Opening prep creates a workspace titled with the client's name, flagged so the UI shows no meeting time.
        var created = mvc.post().uri("/api/v1/meetings").with(user(agentId.toString()))
                .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"" + clientId + "\"}").exchange();
        assertThat(created).hasStatus(201);
        assertThat(created).bodyJson().extractingPath("$.prepOnly").isEqualTo(true);
        assertThat(created).bodyJson().extractingPath("$.title").isEqualTo("Meeting prep - Amelia Tan");
        String workspaceId = com.jayway.jsonpath.JsonPath.read(created.getResponse().getContentAsString(), "$.id");

        // Opening it again returns the same workspace, not a second one.
        var again = mvc.post().uri("/api/v1/meetings").with(user(agentId.toString()))
                .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"" + clientId + "\"}").exchange();
        assertThat(again).hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo(workspaceId);

        // A workspace has no real time, so it is listed regardless of the placeholder window.
        assertThat(mvc.get().uri("/api/v1/meetings").with(user(agentId.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[*].id").asList().containsExactly(workspaceId);

        // And the copilot can be asked about the client straight away.
        var chat = mvc.post().uri("/api/v1/meetings/" + workspaceId + "/conversation/messages")
                .with(user(agentId.toString()))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"content\":\"Prepare me for Amelia.\"}")
                .exchange();
        assertThat(chat).hasStatusOk();
        assertThat(chat.getResponse().getContentAsString()).contains("Relationship status: ACTIVE");
    }

    @Test
    void anAgentCannotOpenPrepForAClientThatIsNotTheirsAndNothingIsStored() throws Exception {
        UUID agentId = UUID.randomUUID();
        UUID someoneElsesClient = UUID.randomUUID();
        UUID ownerAgentId = UUID.randomUUID();
        access.assign(ownerAgentId, someoneElsesClient);

        assertThat(mvc.post().uri("/api/v1/meetings").with(user(agentId.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"" + someoneElsesClient + "\"}"))
                .hasStatus(403);

        assertThat(meetings.findByAgentIdAndClientIdAndPrepOnlyTrue(agentId, someoneElsesClient)).isEmpty();
        assertThat(mvc.get().uri("/api/v1/meetings").with(user(agentId.toString())))
                .hasStatusOk().bodyJson().extractingPath("$.items").asList().isEmpty();
    }

    @Test
    void aRefetchedSourceLeavesItsOlderRowSupersededAndTheCitationNamesTheNewerOne() throws Exception {
        Instant now = Instant.now();
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        access.assign(agentId, clientId);
        clientDirectory.seed(clientId, CONTACT, List.of());
        Meeting meeting = meetings.save(Meeting.schedule(
                UUID.randomUUID(), agentId, clientId, "Quarterly review",
                now.plus(Duration.ofDays(1)), now.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, now));
        String messages = "/api/v1/meetings/" + meeting.id() + "/conversation/messages";

        // The same event, fetched twice with its content changed in between (as when a snippet becomes a full body).
        calendar.seed(clientId, List.of(new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-1", meeting.scheduledStart(), "Portfolio review - first version")));
        assertThat(post(agentId, messages, "{\"content\":\"What is on the calendar?\"}")).hasStatusOk();
        calendar.seed(clientId, List.of(new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-1", meeting.scheduledStart(), "Portfolio review - moved to 11:00")));
        var second = post(agentId, messages, "{\"content\":\"Anything changed?\"}");
        assertThat(second).hasStatusOk();

        // Both rows are kept, the older one flagged, and the count is of live rows - the source is counted once.
        var snapshot = get(agentId, "/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest");
        assertThat(snapshot).hasStatusOk();
        assertThat(snapshot).bodyJson().extractingPath("$.items[?(@.sourceRef=='evt-1')].superseded").asList().containsExactly(true, false);
        assertThat(snapshot).bodyJson().extractingPath("$.itemCount").isEqualTo(1);

        // The citation on the second answer names the live row, so a preview shows the new content, not the stale one.
        String liveRowId = JsonPath.<List<String>>read(json(snapshot), "$.items[?(@.superseded==false)].id").get(0);
        assertThat(JsonPath.<List<String>>read(json(second), "$.sources[*].contextItemId")).containsExactly(liveRowId);
    }

    @Test
    void aPrepWorkspaceOpenedDaysAgoStillFindsTomorrowsCalendarEvent() throws Exception {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        access.assign(agentId, clientId);
        clientDirectory.seed(clientId, CONTACT, List.of());
        String workspaceId = JsonPath.read(json(post(agentId, "/api/v1/meetings", "{\"clientId\":\"" + clientId + "\"}")), "$.id");

        // The workspace's stored start is just when it was opened. Make that ten days ago: it used to anchor the
        // relevance window, which left tomorrow's meeting nine days past the end of it.
        Instant openedTenDaysAgo = Instant.now().minus(Duration.ofDays(10));
        jdbc.update("update meeting set scheduled_start = ?, scheduled_end = ? where id = ?",
                Timestamp.from(openedTenDaysAgo), Timestamp.from(openedTenDaysAgo.plusSeconds(3600)), UUID.fromString(workspaceId));
        calendar.seed(clientId, List.of(new ContextCandidate(
                SourceKind.CALENDAR_EVENT, "evt-next", Instant.now().plus(Duration.ofDays(1)), "Portfolio review - tomorrow")));

        var chat = post(agentId, "/api/v1/meetings/" + workspaceId + "/conversation/messages", "{\"content\":\"What is coming up?\"}");

        assertThat(chat).hasStatusOk();
        assertThat(json(chat)).contains("Portfolio review - tomorrow");
    }

    // --- several chats on one meeting ---------------------------------------------------------------------

    private String json(org.springframework.test.web.servlet.assertj.MvcTestResult result) throws Exception {
        return result.getResponse().getContentAsString();
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult post(UUID agent, String uri, String body) {
        return mvc.post().uri(uri).with(user(agent.toString())).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult patch(UUID agent, String uri, String body) {
        return mvc.patch().uri(uri).with(user(agent.toString())).contentType(MediaType.APPLICATION_JSON).content(body).exchange();
    }

    private org.springframework.test.web.servlet.assertj.MvcTestResult get(UUID agent, String uri) {
        return mvc.get().uri(uri).with(user(agent.toString())).exchange();
    }

    @Test
    void anAgentKeepsSeveralIndependentChatsOnOneClientAndRenamesDeletesAndSavesFromThem() throws Exception {
        UUID agentId = UUID.randomUUID();
        UUID clientId = UUID.randomUUID();
        access.assign(agentId, clientId);
        clientDirectory.seed(clientId, CONTACT, List.of(
                new ContextCandidate(SourceKind.CRM_PROFILE, "client/1", Instant.now(), "Client Amelia Tan. Relationship status: ACTIVE.")));
        String meetingId = JsonPath.read(json(post(agentId, "/api/v1/meetings", "{\"clientId\":\"" + clientId + "\"}")), "$.id");
        String chats = "/api/v1/meetings/" + meetingId + "/chats";

        // Opening a chat, then opening again while it is still empty, hands back the same one.
        var first = post(agentId, chats, "{}");
        assertThat(first).hasStatus(201);
        String chatA = JsonPath.read(json(first), "$.id");
        assertThat(post(agentId, chats, "{}")).hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo(chatA);

        // The first message names the chat (whitespace collapsed, cut at a word boundary).
        assertThat(post(agentId, chats + "/" + chatA + "/messages", "{\"content\":\"Pension   transfer options for Amelia please, in detail\"}"))
                .hasStatusOk();
        assertThat(get(agentId, chats)).hasStatusOk()
                .bodyJson().extractingPath("$.items[0].title").isEqualTo("Pension transfer options for Amelia…");

        // A second chat on a different topic: its history starts empty and holds only its own turns.
        var second = post(agentId, chats, "{}");
        assertThat(second).hasStatus(201);
        String chatB = JsonPath.read(json(second), "$.id");
        String replyInB = JsonPath.read(json(post(agentId, chats + "/" + chatB + "/messages", "{\"content\":\"Mortgage refinancing\"}")), "$.id");
        assertThat(get(agentId, chats + "/" + chatB + "/messages")).hasStatusOk()
                .bodyJson().extractingPath("$.items[*].content").asList().first().isEqualTo("Mortgage refinancing");
        assertThat(get(agentId, chats + "/" + chatA + "/messages")).hasStatusOk()
                .bodyJson().extractingPath("$.items[*].role").asList().containsExactly("AGENT", "ASSISTANT");
        assertThat(json(get(agentId, chats + "/" + chatA + "/messages"))).doesNotContain("Mortgage refinancing");

        // Rename B; the list shows both, most recently active first, with counts.
        assertThat(patch(agentId, chats + "/" + chatB, "{\"title\":\"Mortgage options\"}"))
                .hasStatusOk().bodyJson().extractingPath("$.title").isEqualTo("Mortgage options");
        var listed = get(agentId, chats);
        assertThat(listed).bodyJson().extractingPath("$.items[*].title").asList()
                .containsExactly("Mortgage options", "Pension transfer options for Amelia…");
        assertThat(listed).bodyJson().extractingPath("$.items[0].messageCount").isEqualTo(2);

        // Saving a reply records which chat it came from - and survives that chat being deleted.
        var saved = post(agentId, "/api/v1/meetings/" + meetingId + "/conversation/messages/" + replyInB + "/save-as-document",
                "{\"kind\":\"MEETING_BRIEF\"}");
        assertThat(saved).hasStatusOk();
        assertThat(get(agentId, "/api/v1/meetings/" + meetingId)).hasStatusOk()
                .bodyJson().extractingPath("$.readiness[0].sourceChatTitle").isEqualTo("Mortgage options");

        // Delete B: soft, audited by id only, gone from the list and from every route that names it.
        assertThat(patch(agentId, chats + "/" + chatB, "{\"archived\":true}")).hasStatusOk();
        assertThat(get(agentId, chats)).bodyJson().extractingPath("$.items[*].id").asList().containsExactly(chatA);
        assertThat(get(agentId, chats + "/" + chatB + "/messages")).hasStatus(404);
        assertThat(post(agentId, chats + "/" + chatB + "/messages", "{\"content\":\"still there?\"}")).hasStatus(404);
        assertThat(patch(agentId, chats + "/" + chatB, "{\"title\":\"Revived\"}")).hasStatus(404);
        assertThat(post(agentId, "/api/v1/meetings/" + meetingId + "/conversation/messages/" + replyInB + "/save-as-document",
                "{\"kind\":\"MEETING_BRIEF\"}")).as("a deleted chat's replies are not reachable by id").hasStatus(404);
        // The document saved before the delete stays, and still says where it came from.
        assertThat(get(agentId, "/api/v1/meetings/" + meetingId)).bodyJson()
                .extractingPath("$.readiness[0].sourceChatTitle").isEqualTo("Mortgage options");
        List<CopilotEvent> deletions = events.findByMeetingIdOrderByOccurredAtAsc(UUID.fromString(meetingId)).stream()
                .filter(event -> event.action().equals("CHAT_DELETED")).toList();
        assertThat(deletions).singleElement().satisfies(event -> {
            assertThat(event.detail()).isEqualTo("chat " + chatB);
            assertThat(event.actorId()).isEqualTo(agentId);
            assertThat(event.detail()).doesNotContain("Mortgage");
        });

        // The legacy single-conversation route still works, on a default chat of its own.
        assertThat(post(agentId, "/api/v1/meetings/" + meetingId + "/conversation/messages", "{\"content\":\"Quick legacy question\"}"))
                .hasStatusOk();
        assertThat(get(agentId, chats)).bodyJson().extractingPath("$.items[*].title").asList()
                .containsExactlyInAnyOrder("Conversation", "Pension transfer options for Amelia…");
        assertThat(get(agentId, "/api/v1/meetings/" + meetingId + "/conversation/messages")).hasStatusOk()
                .bodyJson().extractingPath("$.items[0].content").isEqualTo("Quick legacy question");

        // Another Agent assigned the same client is refused everywhere; a chat id under another meeting is not found.
        UUID cover = UUID.randomUUID();
        access.assign(cover, clientId);
        assertThat(get(cover, chats)).hasStatus(403);
        assertThat(post(cover, chats, "{}")).hasStatus(403);
        assertThat(patch(cover, chats + "/" + chatA, "{\"title\":\"Hijacked\"}")).hasStatus(403);
        assertThat(patch(cover, chats + "/" + chatA, "{\"archived\":true}")).hasStatus(403);
        assertThat(get(cover, chats + "/" + chatA + "/messages")).hasStatus(403);
        assertThat(get(agentId, chats)).bodyJson().extractingPath("$.items[*].id").asList().contains(chatA);

        UUID otherClient = UUID.randomUUID();
        access.assign(agentId, otherClient);
        clientDirectory.seed(otherClient, new ClientContact("Daniel Ong", "daniel.ong@example.test"), List.of());
        String otherMeeting = JsonPath.read(json(post(agentId, "/api/v1/meetings", "{\"clientId\":\"" + otherClient + "\"}")), "$.id");
        assertThat(get(agentId, "/api/v1/meetings/" + otherMeeting + "/chats/" + chatA + "/messages")).hasStatus(404);
        assertThat(patch(agentId, "/api/v1/meetings/" + otherMeeting + "/chats/" + chatA, "{\"title\":\"Wrong meeting\"}")).hasStatus(404);
    }
}
