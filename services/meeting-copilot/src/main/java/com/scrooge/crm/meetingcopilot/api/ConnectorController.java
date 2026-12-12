package com.scrooge.crm.meetingcopilot.api;

import com.scrooge.crm.meetingcopilot.api.dto.ConnectResponse;
import com.scrooge.crm.meetingcopilot.api.dto.ConnectorStateResponse;
import com.scrooge.crm.meetingcopilot.api.dto.ConnectorStatusResponse;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Completion;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorConnectionService.Handshake;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorException;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorLandingPort;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorProvider;
import com.scrooge.crm.meetingcopilot.domain.connector.ConnectorView;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * An Agent's own connections to Gmail, Calendar and Zoom: see what is connected, start connecting,
 * disconnect - and the provider's redirect back.
 *
 * <p><b>The callback is the one unauthenticated route in this service</b>, because the provider redirects
 * the Agent's <em>browser</em> to it and a browser navigation carries no bearer token. It is safe because it
 * does nothing unless three independent secrets line up: the one-time {@code state} in the URL, the binding
 * cookie set (HttpOnly, SameSite=Lax) when this same browser started the handshake, and the PKCE verifier
 * that never left the server. See {@link ConnectorConnectionService}. Every failure redirects to the same
 * page and says nothing about which check failed.
 *
 * <p>CSRF: every other route here is authenticated with a bearer token held by the page - there is no
 * ambient cookie credential for a forged request to ride on - so the only cookie-dependent route is the
 * callback, and it is covered by the state/binding/PKCE checks above.
 */
@RestController
@RequestMapping(path = "/api/v1/connectors", produces = MediaType.APPLICATION_JSON_VALUE)
public class ConnectorController {

    /** HttpOnly cookie that ties a handshake to the browser that started it. */
    static final String BINDING_COOKIE = "copilot_oauth_binding";
    private static final String COOKIE_PATH = "/api/v1/connectors";

    private final ConnectorConnectionService connections;
    private final ConnectorLandingPort landing;

    public ConnectorController(ConnectorConnectionService connections, ConnectorLandingPort landing) {
        this.connections = connections;
        this.landing = landing;
    }

    @GetMapping
    public ConnectorStatusResponse status(Authentication authentication) {
        return ConnectorStatusResponse.from(connections.status(CallingAgent.from(authentication).agentId()));
    }

    /** Starts connecting {@code id}: returns the provider URL to send the browser to and sets the binding cookie. */
    @PostMapping("/{id}/connect")
    public ResponseEntity<ConnectResponse> connect(Authentication authentication, HttpServletRequest request, @PathVariable String id) {
        Handshake handshake = connections.begin(CallingAgent.from(authentication).agentId(), provider(id));
        ResponseCookie binding = ResponseCookie.from(BINDING_COOKIE, handshake.bindingToken())
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Lax") // sent on the top-level navigation back from the provider, never on cross-site subrequests
                .path(COOKIE_PATH)
                .maxAge(handshake.lifetime())
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, binding.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new ConnectResponse(handshake.authorizationUrl().toString()));
    }

    /**
     * The provider's redirect. Not authenticated by bearer token - see the class comment. Redirects to the
     * Connectors page whatever happens; the query string says only whether it worked.
     */
    @GetMapping("/{family}/callback")
    public ResponseEntity<Void> callback(
            @PathVariable String family,
            @RequestParam(name = "code", required = false) String code,
            @RequestParam(name = "state", required = false) String state,
            @CookieValue(name = BINDING_COOKIE, required = false) String binding) {
        ConnectorProvider.Family resolved = ConnectorProvider.Family.fromPathSegment(family)
                .orElseThrow(ConnectorException.UnknownConnectorException::new);
        Completion completion = connections.complete(state, binding, resolved, code);
        URI target = completion.connected() ? landing.connected(completion.provider()) : landing.failed(resolved, completion.failure());

        ResponseCookie cleared = ResponseCookie.from(BINDING_COOKIE, "")
                .httpOnly(true).sameSite("Lax").path(COOKIE_PATH).maxAge(0).build();
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(target)
                .header(HttpHeaders.SET_COOKIE, cleared.toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("Referrer-Policy", "no-referrer")
                .build();
    }

    @PostMapping("/{id}/disconnect")
    public ConnectorStateResponse disconnect(Authentication authentication, @PathVariable String id) {
        UUID agentId = CallingAgent.from(authentication).agentId();
        ConnectorProvider provider = provider(id);
        boolean revoked = connections.disconnect(agentId, provider);
        ConnectorView view = connections.status(agentId).stream()
                .filter(candidate -> candidate.provider() == provider)
                .findFirst()
                .orElseThrow();
        return ConnectorStateResponse.from(view, revoked);
    }

    private static ConnectorProvider provider(String id) {
        return ConnectorProvider.fromId(id).orElseThrow(ConnectorException.UnknownConnectorException::new);
    }
}
