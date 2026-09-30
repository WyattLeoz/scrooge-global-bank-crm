package com.scrooge.crm.meetingcopilot.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;

import com.scrooge.crm.meetingcopilot.domain.access.AccessDeniedException;
import com.scrooge.crm.meetingcopilot.domain.access.ClientAccessGrant;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentPromotionService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService.AuthorizedMeeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingOrigin;
import com.scrooge.crm.meetingcopilot.infrastructure.security.SecurityConfig;
import java.time.Clock;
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
 * Allow and deny coverage for {@link MeetingController}. Domain services are
 * Mockito mocks - a slice test proves routing, validation and wiring, not
 * business logic.
 */
@WebMvcTest(MeetingController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {Clock.class, MeetingAccessService.class, DocumentPromotionService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class MeetingControllerTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID AGENT_ID = UUID.randomUUID();

    private final MockMvcTester mvc;
    private final Clock clock;
    private final MeetingAccessService meetingAccess;
    private final DocumentPromotionService documentPromotion;

    MeetingControllerTest(MockMvcTester mvc, Clock clock, MeetingAccessService meetingAccess, DocumentPromotionService documentPromotion) {
        this.mvc = mvc;
        this.clock = clock;
        this.meetingAccess = meetingAccess;
        this.documentPromotion = documentPromotion;
    }

    private static Meeting meeting(UUID agentId, UUID clientId) {
        return Meeting.schedule(UUID.randomUUID(), agentId, clientId, "Quarterly review",
                NOW.plus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1)).plusSeconds(3600), MeetingOrigin.CRM, null, NOW);
    }

    @Test
    void listReturnsTheCallingAgentsUpcomingMeetings() {
        when(clock.instant()).thenReturn(NOW);
        Meeting meeting = meeting(AGENT_ID, UUID.randomUUID());
        when(meetingAccess.upcomingFor(eq(AGENT_ID), any())).thenReturn(List.of(meeting));

        assertThat(mvc.get().uri("/api/v1/meetings").with(user(AGENT_ID.toString())))
                .hasStatusOk()
                .bodyJson().extractingPath("$.items[0].title").isEqualTo("Quarterly review");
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
    void detailIsForbiddenWhenTheAgentIsNotAssignedTheClient() {
        UUID clientId = UUID.randomUUID();
        Meeting meeting = meeting(AGENT_ID, clientId);
        when(meetingAccess.authorize(AGENT_ID, meeting.id())).thenThrow(new AccessDeniedException(AGENT_ID, clientId));

        assertThat(mvc.get().uri("/api/v1/meetings/" + meeting.id()).with(user(AGENT_ID.toString()))).hasStatus(403);
    }
}
