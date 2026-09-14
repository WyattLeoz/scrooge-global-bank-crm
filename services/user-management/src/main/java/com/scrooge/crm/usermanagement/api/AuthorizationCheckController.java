package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.AuthorizationCheckRequest;
import com.scrooge.crm.usermanagement.api.dto.AuthorizationCheckResponse;
import com.scrooge.crm.usermanagement.domain.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.SessionActivity;
import com.scrooge.crm.usermanagement.domain.SessionIdentity;
import jakarta.validation.Valid;
import java.time.Clock;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service authorisation checks.
 *
 * <p>Not a public endpoint. Consuming CRM services call it on every protected
 * request to obtain current committed role, account status and session validity,
 * because token claims alone must never grant CRM permissions. The first check for a
 * refresh-token family also establishes its CRM session and records the CRM login.
 *
 * <p>Returns 200 with {@code granted: false} rather than 401 or 403 on denial.
 * The check itself succeeded — it produced an authoritative negative answer, and
 * the caller is the one that turns that into an HTTP status for the end user.
 * Reserving non-2xx for genuine check failures is what lets callers distinguish
 * "denied" from "could not determine", which they must fail closed on.
 */
@RestController
@RequestMapping(path = "/internal/v1/authorization-checks", produces = MediaType.APPLICATION_JSON_VALUE)
public class AuthorizationCheckController {

    private final AuthorizationCheckService authorizationChecks;
    private final Clock clock;

    public AuthorizationCheckController(AuthorizationCheckService authorizationChecks, Clock clock) {
        this.authorizationChecks = authorizationChecks;
        this.clock = clock;
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public AuthorizationCheckResponse check(@Valid @RequestBody AuthorizationCheckRequest request) {
        AuthorizationDecision decision = authorizationChecks.check(
                new SessionIdentity(request.subject(), request.originJti(), request.authTime()),
                new SessionActivity(request.activityEligible(), request.userInitiated()),
                // Server-minted per request, never read from a caller header. It ties a login this
                // check establishes to the protected request that caused it.
                CorrelationId.fresh());
        return AuthorizationCheckResponse.from(decision, clock.instant());
    }
}
