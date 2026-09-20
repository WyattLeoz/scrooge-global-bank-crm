package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshot;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Invariant 2, named explicitly rather than left implicit in the per-endpoint
 * tests: every generation response is a draft, and no route in the API
 * surface exists to send anything to a client. There is no
 * {@code /send} or {@code /share} path in {@link MeetingPackController} or
 * {@link GeneratedDocumentController} - {@code approve} is the only status a
 * caller can reach that means "ready", and even that never leaves this
 * service.
 */
@WebMvcTest(MeetingPackController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {MeetingAccessService.class, ContextAssemblyService.class, MeetingPackService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class AiBoundarySliceTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();

    private final MockMvcTester mvc;
    private final MeetingAccessService meetingAccess;
    private final ContextAssemblyService contextAssembly;
    private final MeetingPackService meetingPacks;

    AiBoundarySliceTest(MockMvcTester mvc, MeetingAccessService meetingAccess,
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

    private void allow(Meeting meeting, UUID clientId) {
        when(meetingAccess.authorize(AGENT_ID, meeting.id()))
                .thenReturn(new AuthorizedMeeting(new ClientAccessGrant(AGENT_ID, clientId), meeting));
    }

    @Test
    void generatingAMeetingPackNeverReturnsAnApprovedDocument() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        MeetingContextSnapshot snap = MeetingContextSnapshot.build(UUID.randomUUID(), meeting.id(), NOW, 0, 0, NOW);
        UUID packId = UUID.randomUUID();
        List<GeneratedDocument> pack = List.of(
                GeneratedDocument.generate(UUID.randomUUID(), meeting.id(), packId, DocumentKind.MEETING_BRIEF,
                        DocumentStatus.READY_FOR_REVIEW, "brief", NOW),
                GeneratedDocument.generate(UUID.randomUUID(), meeting.id(), packId, DocumentKind.TALKING_POINTS,
                        DocumentStatus.READY_FOR_REVIEW, "points", NOW));
        allow(meeting, clientId);
        when(contextAssembly.requireLatestSnapshot(meeting.id())).thenReturn(snap);
        when(contextAssembly.itemsOf(snap.id())).thenReturn(List.of());
        when(meetingPacks.generatePack(any(), eq(meeting), any())).thenReturn(pack);

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/meeting-packs").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.documents[*].status").asList().containsOnly("READY_FOR_REVIEW");
    }

    @Test
    void generatingAFollowUpNeverReturnsAnApprovedDocument() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(clientId);
        allow(meeting, clientId);
        when(meetingPacks.generateFollowUp(any(), eq(meeting), any())).thenReturn(GeneratedDocument.generate(
                UUID.randomUUID(), meeting.id(), UUID.randomUUID(), DocumentKind.FOLLOW_UP_EMAIL,
                DocumentStatus.READY_FOR_REVIEW, "draft", NOW));

        assertThat(mvc.post().uri("/api/v1/meetings/" + meeting.id() + "/follow-ups")
                        .with(user(AGENT_ID.toString()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"notes\"}"))
                .hasStatusOk()
                .bodyJson().extractingPath("$.status").isEqualTo("READY_FOR_REVIEW");
    }
}
