package com.scrooge.crm.engagementoutreach.api;

import com.scrooge.crm.engagementoutreach.api.dto.FollowUpBoardResponse;
import com.scrooge.crm.engagementoutreach.domain.followup.FollowUpService;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The Agent's Follow-ups board, merged here from their callbacks, Client Management and Smart Case Desk. AGENT only. A
 * source that can't be read is listed in {@code unavailable} and the rest is still returned.
 */
@RestController
@RequestMapping("/api/v1/follow-ups")
class FollowUpController {

    private final FollowUpService followUps;

    FollowUpController(FollowUpService followUps) {
        this.followUps = followUps;
    }

    @GetMapping
    ResponseEntity<FollowUpBoardResponse> board(CallingUser caller) {
        caller.requireAgent();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(FollowUpBoardResponse.of(followUps.board(caller.userId())));
    }
}
