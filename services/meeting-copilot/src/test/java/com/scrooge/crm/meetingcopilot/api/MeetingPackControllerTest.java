package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshot;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentKind;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentStatus;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingPackService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService.AuthorizedMeeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.infrastructure.security.SecurityConfig;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Allow and deny coverage for every endpoint in {@link MeetingPackController}.
 */
@WebMvcTest(MeetingPackController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {MeetingAccessService.class, ContextAssemblyService.class, MeetingPackService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class MeetingPackControllerTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();

    private final MockMvcTester mvc;
    private final MeetingAccessService meetingAccess;
    private final ContextAssemblyService contextAssembly;
    private final MeetingPackService meetingPacks;

    MeetingPackControllerTest(MockMvcTester mvc, MeetingAccessService meetingAccess,
            ContextAssemblyService contextAssembly, MeetingPackService meetingPacks) {
        this.mvc = mvc;
        this.meetingAccess = meetingAccess;
        this.contextAssembly = contextAssembly;
        this.meetingPacks = meetingPacks;
    }

    private static Meeting meeting(UUID clientId) {
        return Meeting.schedule(UUID.randomUUID(), AGENT_ID, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
    }

    private static MeetingContextSnapshot snapshot(UUID meetingId) {
        return MeetingContextSnapshot.build(UUID.randomUUID(), meetingId, NOW, 1, 20, NOW);
    }

    private static ContextItem contextItem(UUID snapshotId) {
        return ContextItem.select(UUID.randomUUID(), snapshotId, SourceKind.CRM_NOTE, "note-1", NOW, "content", "hash", 0);
    }

    private static GeneratedDocument document(UUID meetingId, UUID packId, DocumentKind kind) {
        return GeneratedDocument.generate(UUID.randomUUID(), meetingId, packId, kind, DocumentStatus.READY_FOR_REVIEW, "body", NOW);
    }

    private AuthorizedMeeting allow(Meeting meeting, UUID clientId) {
        AuthorizedMeeting authorized = new AuthorizedMeeting(new ClientAccessGrant(AGENT_ID, clientId), meeting);
        when(meetingAccess.authorize(AGENT_ID, meeting.id())).thenReturn(authorized);
        return authorized;
    }

    private void deny(Meeting meeting, UUID clientId) {
        when(meetingAccess.authorize(AGENT_ID, meeting.id())).thenThrow(new AccessDeniedException(AGENT_ID, clientId));
    }

    // --- POST /context-snapshots ---

    @Test
    void buildSnapshotSucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        MeetingContextSnapshot snap = snapshot(meeting.id());
        allow(meeting, clientId);
        when(contextAssembly.assemble(any(), eq(meeting))).thenReturn(snap);
        when(contextAssembly.itemsOf(snap.id())).thenReturn(List.of());

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots").with(user(AGENT_ID.toString())))
                .hasStatusOk();
    }

    @Test
    void buildSnapshotIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- GET /context-snapshots/latest ---

    @Test
    void latestSnapshotSucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        MeetingContextSnapshot snap = snapshot(meeting.id());
        allow(meeting, clientId);
        when(contextAssembly.requireLatestSnapshot(meeting.id())).thenReturn(snap);
        when(contextAssembly.itemsOf(snap.id())).thenReturn(List.of(contextItem(snap.id())));

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.itemCount").isEqualTo(1);
    }

    @Test
    void latestSnapshotIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/context-snapshots/latest").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- POST /meeting-packs ---

    @Test
    void generatePackSucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        MeetingContextSnapshot snap = snapshot(meeting.id());
        UUID packId = UUID.randomUUID();
        List<GeneratedDocument> pack = List.of(
                document(meeting.id(), packId, DocumentKind.MEETING_BRIEF), document(meeting.id(), packId, DocumentKind.TALKING_POINTS));
        allow(meeting, clientId);
        when(contextAssembly.requireLatestSnapshot(meeting.id())).thenReturn(snap);
        when(contextAssembly.itemsOf(snap.id())).thenReturn(List.of());
        when(meetingPacks.generatePack(any(), eq(meeting), any())).thenReturn(pack);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/meeting-packs").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.documents[0].status").isEqualTo("READY_FOR_REVIEW");
    }

    @Test
    void generatePackIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/meeting-packs").with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- GET /meeting-packs/{packId} ---

    @Test
    void packSucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        UUID packId = UUID.randomUUID();
        allow(meeting, clientId);
        when(meetingPacks.documentsOfPack(packId)).thenReturn(List.of(document(meeting.id(), packId, DocumentKind.MEETING_BRIEF)));

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/meeting-packs/" + packId).with(user(AGENT_ID.toString())))
                .hasStatusOk();
    }

    @Test
    void packIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id() + "/meeting-packs/" + UUID.randomUUID())
                        .with(user(AGENT_ID.toString())))
                .hasStatus(403);
    }

    // --- POST /follow-ups ---

    @Test
    void generateFollowUpSucceedsWhenAuthorized() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        when(meetingPacks.generateFollowUp(any(), eq(meeting), eq("Client wants a summary.")))
                .thenReturn(document(meeting.id(), UUID.randomUUID(), DocumentKind.FOLLOW_UP_EMAIL));

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/follow-ups")
                        .with(user(AGENT_ID.toString()))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"Client wants a summary.\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.kind").isEqualTo("FOLLOW_UP_EMAIL");
    }

    @Test
    void generateFollowUpIsForbiddenWhenDenied() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        deny(meeting, clientId);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/follow-ups")
                        .with(user(AGENT_ID.toString()))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"Client wants a summary.\"}"))
                .hasStatus(403);
    }

    @Test
    void generateFollowUpRejectsBlankNotes() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/follow-ups")
                        .with(user(AGENT_ID.toString()))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"\"}"))
                .hasStatus(400);
    }
}
