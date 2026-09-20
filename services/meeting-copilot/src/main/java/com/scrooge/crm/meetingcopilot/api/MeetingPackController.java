package com.scrooge.crm.meetingcopilot.api;

import com.scrooge.crm.meetingcopilot.api.dto.ContextSnapshotResponse;
import com.scrooge.crm.meetingcopilot.api.dto.GenerateFollowUpRequest;
import com.scrooge.crm.meetingcopilot.api.dto.GeneratedDocumentResponse;
import com.scrooge.crm.meetingcopilot.api.dto.MeetingPackResponse;
import com.scrooge.crm.meetingcopilot.domain.context.ContextAssemblyService;
import com.scrooge.crm.meetingcopilot.domain.context.MeetingContextSnapshot;
import com.scrooge.crm.meetingcopilot.domain.generation.GeneratedDocument;
import com.scrooge.crm.meetingcopilot.domain.generation.MeetingPackService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService.AuthorizedMeeting;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Per-meeting context and generation flow: build a snapshot, generate the
 * Smart Meeting Pack, generate a follow-up. Every action authorizes
 * agent-to-client access first, via {@link MeetingAccessService} - no
 * client data is read before that passes (invariant 1).
 */
@RestController
@RequestMapping(path = "/api/v1/meetings/{meetingId}", produces = MediaType.APPLICATION_JSON_VALUE)
public class MeetingPackController {

    private final MeetingAccessService meetingAccess;
    private final ContextAssemblyService contextAssembly;
    private final MeetingPackService meetingPacks;

    public MeetingPackController(MeetingAccessService meetingAccess, ContextAssemblyService contextAssembly, MeetingPackService meetingPacks) {
        this.meetingAccess = meetingAccess;
        this.contextAssembly = contextAssembly;
        this.meetingPacks = meetingPacks;
    }

    @PostMapping("/context-snapshots")
    public ContextSnapshotResponse buildSnapshot(Authentication authentication, @PathVariable UUID meetingId) {
        AuthorizedMeeting authorized = authorize(authentication, meetingId);
        MeetingContextSnapshot snapshot = contextAssembly.assemble(authorized.grant(), authorized.meeting());
        return ContextSnapshotResponse.from(snapshot, contextAssembly.itemsOf(snapshot.id()));
    }

    @GetMapping("/context-snapshots/latest")
    public ContextSnapshotResponse latestSnapshot(Authentication authentication, @PathVariable UUID meetingId) {
        authorize(authentication, meetingId);
        MeetingContextSnapshot snapshot = contextAssembly.requireLatestSnapshot(meetingId);
        return ContextSnapshotResponse.from(snapshot, contextAssembly.itemsOf(snapshot.id()));
    }

    @PostMapping("/meeting-packs")
    public MeetingPackResponse generatePack(Authentication authentication, @PathVariable UUID meetingId) {
        AuthorizedMeeting authorized = authorize(authentication, meetingId);
        MeetingContextSnapshot snapshot = contextAssembly.requireLatestSnapshot(meetingId);
        List<GeneratedDocument> pack = meetingPacks.generatePack(authorized.grant(), authorized.meeting(), contextAssembly.itemsOf(snapshot.id()));
        return MeetingPackResponse.from(pack.get(0).packId(), meetingId, pack);
    }

    @GetMapping("/meeting-packs/{packId}")
    public MeetingPackResponse pack(Authentication authentication, @PathVariable UUID meetingId, @PathVariable UUID packId) {
        authorize(authentication, meetingId);
        List<GeneratedDocument> pack = meetingPacks.documentsOfPack(packId).stream()
                .filter(document -> document.meetingId().equals(meetingId))
                .toList();
        return MeetingPackResponse.from(packId, meetingId, pack);
    }

    @PostMapping("/follow-ups")
    public GeneratedDocumentResponse generateFollowUp(
            Authentication authentication, @PathVariable UUID meetingId, @Valid @RequestBody GenerateFollowUpRequest request) {
        AuthorizedMeeting authorized = authorize(authentication, meetingId);
        return GeneratedDocumentResponse.from(meetingPacks.generateFollowUp(authorized.grant(), authorized.meeting(), request.notes()));
    }

    private AuthorizedMeeting authorize(Authentication authentication, UUID meetingId) {
        return meetingAccess.authorize(CallingAgent.from(authentication).agentId(), meetingId);
    }
}
