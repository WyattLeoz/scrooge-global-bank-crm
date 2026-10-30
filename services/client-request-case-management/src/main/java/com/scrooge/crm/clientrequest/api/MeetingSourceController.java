package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.ConnectFirefliesRequest;
import com.scrooge.crm.clientrequest.api.dto.ConnectResponse;
import com.scrooge.crm.clientrequest.api.dto.MeetingSourcesResponse;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import com.scrooge.crm.clientrequest.domain.meetings.MeetingSourceService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The agent's own meeting sources: Google Calendar, connected here with its own consent, and the Fireflies
 * key. Agents only: the staff read guard refuses everyone else.
 */
@RestController
@RequestMapping("/api/v1/mailbox/meeting-sources")
public class MeetingSourceController {

    /** Its own cookie, so a Gmail handshake and a Calendar handshake started together cannot be mixed up. */
    static final String BINDING_COOKIE = "crm_calendar_binding";
    private static final String COOKIE_PATH = "/api/v1/mailbox";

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

    @PostMapping("/calendar/connect")
    ResponseEntity<ConnectResponse> connectCalendar(Authentication caller, HttpServletRequest request) {
        MailboxConnectionService.Handshake handshake = sources.beginCalendar(caller.getName());
        ResponseCookie binding = ResponseCookie.from(BINDING_COOKIE, handshake.bindingToken())
            .httpOnly(true)
            .secure(request.isSecure())
            .sameSite("Lax")
            .path(COOKIE_PATH)
            .maxAge(handshake.lifetime())
            .build();
        return ResponseEntity.ok()
            .header(HttpHeaders.SET_COOKIE, binding.toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(new ConnectResponse(handshake.authorizationUrl().toString()));
    }

    /** Google redirects the browser here, so like the Gmail callback it has no bearer token; see {@link MailboxController}. */
    @GetMapping("/calendar/callback")
    ResponseEntity<Void> calendarCallback(
        @RequestParam(name = "code", required = false) String code,
        @RequestParam(name = "state", required = false) String state,
        @CookieValue(name = BINDING_COOKIE, required = false) String binding
    ) {
        boolean connected = sources.completeCalendar(state, binding, code);
        ResponseCookie cleared = ResponseCookie.from(BINDING_COOKIE, "").httpOnly(true).sameSite("Lax").path(COOKIE_PATH).maxAge(0).build();
        return ResponseEntity.status(HttpStatus.FOUND)
            .location(sources.calendarLandingUrl(connected))
            .header(HttpHeaders.SET_COOKIE, cleared.toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header("Referrer-Policy", "no-referrer")
            .build();
    }

    @DeleteMapping("/calendar")
    ResponseEntity<Void> disconnectCalendar(Authentication caller) {
        sources.disconnectCalendar(caller.getName());
        return ResponseEntity.noContent().build();
    }
}