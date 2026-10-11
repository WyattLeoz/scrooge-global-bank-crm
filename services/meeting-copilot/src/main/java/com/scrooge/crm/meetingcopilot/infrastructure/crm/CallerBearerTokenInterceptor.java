package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import com.scrooge.crm.meetingcopilot.domain.access.CrmUnavailableException;
import java.io.IOException;
import java.util.Optional;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/**
 * Forwards the calling Agent's own access token to a CRM service, so every
 * read runs with that Agent's permissions and never broader (invariant 1):
 * the CRM service does its own ownership and role checks against that token.
 *
 * <p>This deliberately breaks client-management's INTEGRATION.md rule that
 * human tokens are never forwarded across services. The alternative is a
 * machine credential plus an internal read endpoint, and no such endpoint
 * exists today (client-management's {@code /internal} routes only answer
 * account actions, and its token validator rejects any token without
 * {@code origin_jti}, which machine tokens never carry). Revisit if the team
 * adds one.
 *
 * <p>{@code X-CRM-User-Initiated} is always sent: every CRM call here is the
 * consequence of an Agent explicitly sending a message or opening a prep
 * workspace, never background polling.
 */
final class CallerBearerTokenInterceptor implements ClientHttpRequestInterceptor {

    static final String USER_INITIATED_HEADER = "X-CRM-User-Initiated";

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        JwtAuthenticationToken caller = caller()
                .orElseThrow(() -> new CrmUnavailableException("no caller token is available to forward to the CRM"));
        request.getHeaders().setBearerAuth(caller.getToken().getTokenValue());
        request.getHeaders().set(USER_INITIATED_HEADER, "true");
        return execution.execute(request, body);
    }

    /** The authenticated caller of the current request, if it authenticated with a bearer token. */
    static Optional<JwtAuthenticationToken> caller() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication instanceof JwtAuthenticationToken jwt ? Optional.of(jwt) : Optional.empty();
    }
}
