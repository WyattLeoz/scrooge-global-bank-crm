package com.scrooge.crm.meetingcopilot.api;

import com.scrooge.crm.meetingcopilot.api.dto.MeetingDetailResponse;
import com.scrooge.crm.meetingcopilot.api.dto.MeetingPage;
import com.scrooge.crm.meetingcopilot.api.dto.MeetingResponse;
import com.scrooge.crm.meetingcopilot.api.dto.StartMeetingPrepRequest;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentPromotionService;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.meeting.Meeting;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingPreparationService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingPreparationService.PrepWorkspace;
import jakarta.validation.Valid;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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
    private final ChatLifecycleService chatLifecycle;
    private final MeetingPreparationService meetingPreparation;

    public MeetingController(
            Clock clock, MeetingAccessService meetingAccess, DocumentPromotionService documentPromotion,
            ChatLifecycleService chatLifecycle, MeetingPreparationService meetingPreparation) {
        this.clock = clock;
        this.meetingAccess = meetingAccess;
        this.documentPromotion = documentPromotion;
        this.chatLifecycle = chatLifecycle;
        this.meetingPreparation = meetingPreparation;
    }

    /**
     * Opens a prep workspace for one of the calling Agent's clients. 201 when
     * created, 200 when the Agent already had one for this client. 403 if the
     * client is not theirs (checked before anything is stored), 503 if that
     * could not be verified.
     */
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<MeetingResponse> startPrep(Authentication authentication, @Valid @RequestBody StartMeetingPrepRequest request) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        PrepWorkspace workspace = meetingPreparation.start(agentId, request.clientId());
        MeetingResponse body = MeetingResponse.from(workspace.meeting());
        return workspace.created()
                ? ResponseEntity.created(URI.create("/api/v1/meetings/" + body.id())).body(body)
                : ResponseEntity.ok(body);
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
        List<GeneratedDocument> documents = documentPromotion.documentsOf(meetingId);
        // Deleted chats are named too: a document saved from a chat the Agent later deleted still says where it came from.
        Map<UUID, String> chatTitles = chatLifecycle.titlesOf(documents.stream().flatMap(document -> document.sourceChatId().stream()).toList());
        return MeetingDetailResponse.from(meeting, documents, chatTitles);
    }
}
