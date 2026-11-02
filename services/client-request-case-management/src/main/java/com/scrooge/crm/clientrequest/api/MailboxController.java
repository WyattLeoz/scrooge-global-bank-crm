package com.scrooge.crm.clientrequest.api;

import com.scrooge.crm.clientrequest.api.dto.ConnectResponse;
import com.scrooge.crm.clientrequest.api.dto.MailboxPreferenceRequest;
import com.scrooge.crm.clientrequest.api.dto.MailboxPreferenceResponse;
import com.scrooge.crm.clientrequest.api.dto.MailboxStatusResponse;
import com.scrooge.crm.clientrequest.api.dto.SendClientEmailRequest;
import com.scrooge.crm.clientrequest.domain.mailbox.ClientEmailService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailIntakeService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxAuthorizationPort;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxConnectionService;
import com.scrooge.crm.clientrequest.domain.mailbox.MailboxPreferenceService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The agent's own Gmail: connect, disconnect, fetch preferences, and fetching client emails into cases.
 *
 * <p>The callback is the one route without a bearer token, because Google redirects the browser to it.
 * It does nothing unless the one-time state, the HttpOnly binding cookie set when this browser started
 * the handshake, and the server-held PKCE verifier all line up; see {@link MailboxConnectionService}.
 */
@RestController
@RequestMapping("/api/v1/mailbox")
public class MailboxController {

    static final String BINDING_COOKIE = "crm_gmail_binding";
    private static final String COOKIE_PATH = "/api/v1/mailbox";

    private final MailboxConnectionService connections;
    private final MailboxPreferenceService preferences;
    private final MailIntakeService intake;
    private final ClientEmailService clientEmail;

    public MailboxController(MailboxConnectionService connections, MailboxPreferenceService preferences, MailIntakeService intake,
                             ClientEmailService clientEmail) {
        this.connections = connections;
        this.preferences = preferences;
        this.intake = intake;
        this.clientEmail = clientEmail;
    }

    @GetMapping
    MailboxStatusResponse status(Authentication caller) {
        return MailboxStatusResponse.from(connections.status(caller.getName()));
    }

    @PostMapping("/connect")
    ResponseEntity<ConnectResponse> connect(Authentication caller, HttpServletRequest request) {
        MailboxConnectionService.Handshake handshake = connections.begin(caller.getName());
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

    @GetMapping("/callback")
    ResponseEntity<Void> callback(
        @RequestParam(name = "code", required = false) String code,
        @RequestParam(name = "state", required = false) String state,
        @CookieValue(name = BINDING_COOKIE, required = false) String binding
    ) {
        boolean connected = connections.complete(state, binding, code);
        ResponseCookie cleared = ResponseCookie.from(BINDING_COOKIE, "").httpOnly(true).sameSite("Lax").path(COOKIE_PATH).maxAge(0).build();
        return ResponseEntity.status(HttpStatus.FOUND)
            .location(connections.landingUrl(connected, MailboxAuthorizationPort.Purpose.GMAIL))
            .header(HttpHeaders.SET_COOKIE, cleared.toString())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .header("Referrer-Policy", "no-referrer")
            .build();
    }

    @PostMapping("/disconnect")
    MailboxStatusResponse disconnect(Authentication caller) {
        connections.disconnect(caller.getName());
        intake.disconnected(caller.getName());
        return MailboxStatusResponse.from(connections.status(caller.getName()));
    }

    @GetMapping("/preferences")
    MailboxPreferenceResponse preferences(Authentication caller) {
        return MailboxPreferenceResponse.from(preferences.forAgent(caller.getName()));
    }

    @PutMapping("/preferences")
    MailboxPreferenceResponse updatePreferences(@Valid @RequestBody MailboxPreferenceRequest request, Authentication caller) {
        return MailboxPreferenceResponse.from(preferences.update(caller.getName(), request.lookbackDays(), request.label(),
            request.skipPromotionsAndSocial(), request.attachmentsOnly(), request.keywords()));
    }

    @PostMapping("/fetch")
    MailIntakeService.FetchResult fetch(Authentication caller) {
        return intake.fetch(caller.getName());
    }

    /** A new email from the agent's Gmail to one of their clients, such as a birthday note from a reminder. */
    @PostMapping("/messages")
    @ResponseStatus(HttpStatus.CREATED)
    ClientEmailService.Sent send(@Valid @RequestBody SendClientEmailRequest request, Authentication caller) {
        return clientEmail.send(caller.getName(), request.clientId(), request.subject(), request.body());
    }
}
