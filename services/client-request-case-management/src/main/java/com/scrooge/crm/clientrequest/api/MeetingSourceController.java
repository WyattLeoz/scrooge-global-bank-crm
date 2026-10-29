package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.ConnectFirefliesRequest;
import com.scrooge.crm.clientrequest.api.dto.MeetingSourcesResponse;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The agent's own meeting sources. Google Calendar is connected with Gmail (see {@link MailboxController});
 * the Fireflies key is saved here. Agents only: the staff read guard refuses everyone else.
 */
@RestController
@RequestMapping("/api/v1/mailbox/meeting-sources")
public class MeetingSourceController {

    private final MeetingSourceService sources;

    public MeetingSourceController(MeetingSourceService sources) {
        this.sources = sources;
    }

    @GetMapping
    MeetingSourcesResponse status(Authentication caller) {
        return MeetingSourcesResponse.from(sources.sources(caller.getName()));
    }

    /** Verified with Fireflies before it is saved; a key Fireflies refuses answers 422 and is not kept. */
    @PutMapping("/fireflies")
    MeetingSourcesResponse.Fireflies connectFireflies(@Valid @RequestBody ConnectFirefliesRequest request, Authentication caller) {
        return MeetingSourcesResponse.from(sources.connectFireflies(caller.getName(), request.apiKey()));
    }

    @DeleteMapping("/fireflies")
    ResponseEntity<Void> disconnectFireflies(Authentication caller) {
        sources.disconnectFireflies(caller.getName());
        return ResponseEntity.noContent().build();
    }
}