package com.scrooge.crm.meetingcopilot.api;

import com.scrooge.crm.meetingcopilot.api.dto.MeetingDetailResponse;
import com.scrooge.crm.meetingcopilot.api.dto.MeetingPage;
import com.scrooge.crm.meetingcopilot.api.dto.MeetingResponse;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentPromotionService;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import java.time.Clock;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * An Agent's upcoming meetings and one meeting's readiness detail.
 *
 * <p>{@link #list} is scoped by the calling Agent's own ID by construction,
 * so it needs no separate access check. {@link #detail} accepts any meeting
 * ID, so {@link MeetingAccessService} authorizes agent-to-client access
 * before returning anything - invariant 1.
 */
@RestController
@RequestMapping(path = "/api/v1/meetings", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeetingController {

    private final Clock clock;
    private final MeetingAccessService meetingAccess;
    private final DocumentPromotionService documentPromotion;

    public MeetingController(Clock clock, MeetingAccessService meetingAccess, DocumentPromotionService documentPromotion) {
        this.clock = clock;
        this.meetingAccess = meetingAccess;
        this.documentPromotion = documentPromotion;
    }

    @GetMapping
    public MeetingPage list(Authentication authentication) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        return new MeetingPage(meetingAccess.upcomingFor(agentId, clock.instant()).stream().map(MeetingResponse::from).toList());
    }

    @GetMapping("/{meetingId}")
    public MeetingDetailResponse detail(Authentication authentication, @PathVariable UUID meetingId) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        Meeting meeting = meetingAccess.authorize(agentId, meetingId).meeting();
        return MeetingDetailResponse.from(meeting, documentPromotion.documentsOf(meetingId));
    }
}
