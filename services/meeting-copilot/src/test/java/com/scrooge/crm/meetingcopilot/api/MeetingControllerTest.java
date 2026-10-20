package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentPromotionService;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService.AuthorizedMeeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingPreparationService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingPreparationService.PrepWorkspace;
import com.scrooge.crm.meetingcopilot.infrastructure.security.SecurityConfig;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Allow and deny coverage of {@link MeetingController}. Domain services are
 * Mockito mocks - a slice test proves routing, validation and wiring, not
 * business logic.
 */
@WebMvcTest(MeetingController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {
    Clock.class, MeetingAccessService.class, DocumentPromotionService.class, ChatLifecycleService.class, MeetingPreparationService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class MeetingControllerTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.scrooge.crm.meetingcopilot.infrastructure.security.StaffReadGuard staffReadGuard;

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();

    private final MockMvcTester mvc;
    private final Clock clock;
    private final MeetingAccessService meetingAccess;
    private final DocumentPromotionService documentPromotion;
    private final ChatLifecycleService chats;
    private final MeetingPreparationService meetingPreparation;

    MeetingControllerTest(
            MockMvcTester mvc, Clock clock, MeetingAccessService meetingAccess,
            DocumentPromotionService documentPromotion, ChatLifecycleService chats, MeetingPreparationService meetingPreparation) {
        this.mvc = mvc;
        this.clock = clock;
        this.meetingAccess = meetingAccess;
        this.documentPromotion = documentPromotion;
        this.chats = chats;
        this.meetingPreparation = meetingPreparation;
    }

    private static Meeting meeting(UUID agentId, UUID clientId) {
        return Meeting.schedule(UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
    }

    private static Meeting prep(UUID agentId, UUID clientId) {
        return Meeting.openPrep(UUID.randomUUID(), agentId, clientId, "Meeting prep - Amelia Tan", NOW);
    }

    @Test
    void listReturnsTheCallingAgentsUpcomingMeetings() {
        when(clock.instant()).thenReturn(NOW);
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(AGENT_ID, clientId);
        when(meetingAccess.upcomingFor(eq(AGENT_ID), any())).thenReturn(List.of(meeting));

        assertThat(mvc.get().uri("/api/v1/meetings").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[0].title").isEqualTo("Quarterly review");
        assertThat(mvc.get().uri("/api/v1/meetings").with(user(AGENT_ID.toString())))
                .bodyJson().extractingPath("$.items[0].clientId").isEqualTo(clientId.toString());
        assertThat(mvc.get().uri("/api/v1/meetings").with(user(AGENT_ID.toString())))
                .bodyJson().extractingPath("$.items[0].prepOnly").isEqualTo(false);
    }

    @Test
    void aCallersMistakeIsA4xxNeverA500() {
        // Found by driving the running app: Spring MVC's own client errors used to fall into the catch-all and
        // read as server faults. Each of these is the caller's doing and must say so, without echoing the input.
        var agent = user(AGENT_ID.toString());

        assertThat(mvc.get().uri("/api/v1/meetings/not-a-uuid").with(agent)).hasStatus(400)
                .bodyJson().extractingPath("$.detail").isEqualTo("The request is malformed.");
        assertThat(mvc.get().uri("/api/v1/meetings/").with(agent)).hasStatus(404);
        assertThat(mvc.get().uri("/api/v1/no-such-resource").with(agent)).hasStatus(404);
        assertThat(mvc.delete().uri("/api/v1/meetings").with(agent)).hasStatus(405);
        assertThat(mvc.post().uri("/api/v1/meetings").with(agent).contentType(MediaType.APPLICATION_JSON).content("{\"clientId\": "))
                .hasStatus(400);
        assertThat(mvc.post().uri("/api/v1/meetings").with(agent).contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"not-a-uuid\"}"))
                .hasStatus(400);
    }

    @Test
    void listWithoutAuthenticationIsRejected() {
        assertThat(mvc.get().uri("/api/v1/meetings")).hasStatus(401);
    }

    @Test
    void detailReturnsReadinessWhenTheAgentIsAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(AGENT_ID, clientId);
        when(meetingAccess.authorize(AGENT_ID, meeting.id()))
                .thenReturn(new AuthorizedMeeting(new ClientAccessGrant(AGENT_ID, clientId), meeting));
        when(documentPromotion.documentsOf(meeting.id())).thenReturn(List.of());

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id()).with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.title").isEqualTo("Quarterly review");
    }

    @Test
    void detailListsDocumentsNewestFirstWithTheirCreationTimeAndSourceChat() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(AGENT_ID, clientId);
        UUID chatId = UUID.randomUUID();
        UUID deletedChatId = UUID.randomUUID();
        GeneratedDocument older = GeneratedDocument.generate(UUID.randomUUID(), meeting.id(), UUID.randomUUID(),
                DocumentKind.MEETING_BRIEF, DocumentStatus.READY_FOR_REVIEW, "old", chatId, NOW);
        GeneratedDocument newer = GeneratedDocument.generate(UUID.randomUUID(), meeting.id(), UUID.randomUUID(),
                DocumentKind.MEETING_BRIEF, DocumentStatus.READY_FOR_REVIEW, "new", deletedChatId, NOW.plusSeconds(60));
        GeneratedDocument beforeChatsWereRecorded = GeneratedDocument.generate(UUID.randomUUID(), meeting.id(), UUID.randomUUID(),
                DocumentKind.TALKING_POINTS, DocumentStatus.READY_FOR_REVIEW, "legacy", NOW.minusSeconds(60));
        when(meetingAccess.authorize(AGENT_ID, meeting.id()))
                .thenReturn(new AuthorizedMeeting(new ClientAccessGrant(AGENT_ID, clientId), meeting));
        when(documentPromotion.documentsOf(meeting.id())).thenReturn(List.of(older, beforeChatsWereRecorded, newer));
        // The titles lookup includes deleted chats, so a document from a chat the Agent deleted still names it.
        when(chats.titlesOf(any())).thenReturn(Map.of(chatId, "Pension review", deletedChatId, "Deleted topic"));

        var result = mvc.get().uri("/api/v1/meetings/" + meeting.id()).with(user(AGENT_ID.toString()));

        assertThat(result).hasStatusOk();
        assertThat(result).bodyJson().extractingPath("$.readiness[0].documentId").isEqualTo(newer.id().toString());
        assertThat(result).bodyJson().extractingPath("$.readiness[0].sourceChatTitle").isEqualTo("Deleted topic");
        assertThat(result).bodyJson().extractingPath("$.readiness[0].createdAt").isEqualTo("2026-01-15T09:01:00Z");
        assertThat(result).bodyJson().extractingPath("$.readiness[1].sourceChatTitle").isEqualTo("Pension review");
        assertThat(result).bodyJson().extractingPath("$.readiness[1].sourceChatId").isEqualTo(chatId.toString());
        assertThat(result).bodyJson().extractingPath("$.readiness[2].documentId").isEqualTo(beforeChatsWereRecorded.id().toString());
        assertThat(result).bodyJson().extractingPath("$.readiness[2].sourceChatId").isNull();
    }

    @Test
    void detailIsForbiddenWhenTheAgentIsNotAssignedTheClient() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(AGENT_ID, clientId);
        when(meetingAccess.authorize(AGENT_ID, meeting.id())).thenThrow(new AccessDeniedException(AGENT_ID, clientId));

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id()).with(user(AGENT_ID.toString()))).hasStatus(403);
    }

    @Test
    void startPrepCreatesAWorkspaceForTheCallingAgentsClient() {
        UUID clientId = UUID.randomUUID();
        Meeting workspace = prep(AGENT_ID, clientId);
        when(meetingPreparation.start(AGENT_ID, clientId)).thenReturn(new PrepWorkspace(workspace, true));

        var result = mvc.post().uri("/api/v1/meetings").with(user(AGENT_ID.toString()))
                .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"" + clientId + "\"}");

        assertThat(result).hasStatus(201).hasHeader("Location", "/api/v1/meetings/" + workspace.id());
        assertThat(result).bodyJson().extractingPath("$.prepOnly").isEqualTo(true);
        assertThat(result).bodyJson().extractingPath("$.clientId").isEqualTo(clientId.toString());
        assertThat(result).bodyJson().extractingPath("$.title").isEqualTo("Meeting prep - Amelia Tan");
    }

    @Test
    void startPrepReturnsTheExistingWorkspaceInsteadOfCreatingASecond() {
        UUID clientId = UUID.randomUUID();
        Meeting workspace = prep(AGENT_ID, clientId);
        when(meetingPreparation.start(AGENT_ID, clientId)).thenReturn(new PrepWorkspace(workspace, false));

        assertThat(mvc.post().uri("/api/v1/meetings").with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"" + clientId + "\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.id").isEqualTo(workspace.id().toString());
    }

    @Test
    void startPrepIsForbiddenForAClientTheAgentDoesNotOwn() {
        UUID clientId = UUID.randomUUID();
        when(meetingPreparation.start(AGENT_ID, clientId)).thenThrow(new AccessDeniedException(AGENT_ID, clientId));

        assertThat(mvc.post().uri("/api/v1/meetings").with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"" + clientId + "\"}"))
                .hasStatus(403);
    }

    @Test
    void startPrepFailsClosedWhenOwnershipCannotBeVerified() {
        UUID clientId = UUID.randomUUID();
        when(meetingPreparation.start(AGENT_ID, clientId)).thenThrow(new CrmUnavailableException("client-management timed out"));

        assertThat(mvc.post().uri("/api/v1/meetings").with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"" + clientId + "\"}"))
                .hasStatus(503);
    }

    @Test
    void startPrepRejectsARequestWithoutAClientId() {
        assertThat(mvc.post().uri("/api/v1/meetings").with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .hasStatus(400);
        verify(meetingPreparation, never()).start(any(), any());
    }

    @Test
    void startPrepWithoutAuthenticationIsRejectedAndNothingIsStarted() {
        assertThat(mvc.post().uri("/api/v1/meetings")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"clientId\":\"" + UUID.randomUUID() + "\"}"))
                .hasStatus(401);
        verify(meetingPreparation, never()).start(any(), any());
    }
}
