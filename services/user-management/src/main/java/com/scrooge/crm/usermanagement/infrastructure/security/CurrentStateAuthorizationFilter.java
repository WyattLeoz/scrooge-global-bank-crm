package com.scrooge.crm.usermanagement.infrastructure.security;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision.DenialReason;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextHolderStrategy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.filter.OncePerRequestFilter;
import java.util.regex.Pattern;

/**
 * The entry authorisation check for every {@code /api/**} request from a CRM user.
 *
 * <p>A valid token is not access. Before any controller runs, this asks
 * {@link AuthorizationCheckService} - in process, exactly as a consuming service asks over HTTP -
 * whether the token's session and account currently permit protected access, establishing the
 * session on its first request. On success the caller reaches the controller as an {@link Actor}
 * via {@code @AuthenticationPrincipal}; no controller can forget to check, because none is ever
 * reached without it. The exact-route exceptions are onboarding completion, logout and the
 * page-hidden report: those controllers receive the token's {@code SessionIdentity}, never an
 * {@link Actor}. The page-hidden report stays out of the check so it can neither establish nor
 * extend a session, nor clear the very mark it sets.
 *
 * <p>User Management classifies all of its own {@code /api/**} routes as activity-eligible. The
 * only per-request activity signal is the agreed {@value #USER_INITIATED_HEADER} header with the
 * value {@code true}, which the shared frontend sends for user-initiated requests and never for
 * polling, prefetching or token refresh. The browser can send the header but cannot change the
 * route classification.
 *
 * <p>Refusals: a session that is unknown, ended, expired or not this token's is 401, because
 * signing in again is the remedy; an account that is not active or is mid credential transition
 * is 403. If the check cannot complete, the request is refused with 503 - never allowed on stale
 * permissions.
 *
 * <p>Not a bean: registered only inside the security filter chain, after bearer-token
 * authentication. A {@code Filter} bean would also be registered with the servlet container and
 * run twice.
 */
final class CurrentStateAuthorizationFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(CurrentStateAuthorizationFilter.class);

    static final String USER_INITIATED_HEADER = "X-CRM-User-Initiated";

    /**
     * The one user API route a PENDING user may reach. {@code OnboardingService} makes every decision
     * the check would have, and sends any caller who is not pending through the check itself.
     */
    static final String ONBOARDING_COMPLETION_PATH = "/api/v1/me/onboarding-completions";

    /** The one idempotent replay route a terminated session may reach. */
    static final String LOGOUT_PATH = "/api/v1/me/logout";

    /** The browser's best-effort "this page went away"; {@code PageHiddenService} decides. */
    static final String PAGE_HIDDEN_PATH = "/api/v1/me/session/page-hidden";

    /** A newly authenticated user may settle a marker left by an uncertain credential call. */
    static final String CREDENTIAL_TRANSITION_COMPLETION_PATH = "/api/v1/me/credential-transition-completions";
    static final String MFA_RECOVERY_COMPLETION_PATH = "/api/v1/me/mfa-recovery-completions";
    static final String PASSWORD_RESET_REQUEST_PATH = "/api/v1/password-reset-requests";
    static final String PASSWORD_RESET_COMPLETION_PATH = "/api/v1/password-reset-completions";

    private static final Pattern EMAIL_CHANGE_VERIFICATION_PATH = Pattern.compile(
            "^/api/v1/users/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
                    + "/email-change-requests/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}/verifications$");

    private final AuthorizationCheckService authorizationChecks;
    private final SecurityProblemResponses problems;
    private final SecurityContextHolderStrategy contexts = SecurityContextHolder.getContextHolderStrategy();

    CurrentStateAuthorizationFilter(AuthorizationCheckService authorizationChecks, SecurityProblemResponses problems) {
        this.authorizationChecks = authorizationChecks;
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        // "/api" itself as well as everything beneath it: exactly what the /api/** authorisation rule
        // admits. A prefix test on "/api/" alone would let the bare path through unchecked, while
        // a bare "/api" prefix would wrongly claim unrelated paths such as "/apiary".
        boolean userApi = path.equals("/api") || path.startsWith("/api/");
        return !userApi || isOnboardingCompletion(request, path) || isLogout(request, path)
                || isPageHidden(request, path)
                || isCredentialTransitionCompletion(request, path) || isMfaRecoveryCompletion(request, path) || isEmailChangeVerification(request, path)
                || isPublicPasswordReset(request, path)
                || ("GET".equals(request.getMethod()) && "/api/v1/me/mfa-recovery-status".equals(path));
    }

    /**
     * Exact method and exact path. A trailing slash, a sub-path, another method or another letter case
     * stays checked - and is refused for a pending user - rather than widening the exemption.
     */
    private static boolean isOnboardingCompletion(HttpServletRequest request, String path) {
        return "POST".equals(request.getMethod()) && ONBOARDING_COMPLETION_PATH.equals(path);
    }

    private static boolean isLogout(HttpServletRequest request, String path) {
        return "POST".equals(request.getMethod()) && LOGOUT_PATH.equals(path);
    }

    private static boolean isPageHidden(HttpServletRequest request, String path) {
        return "POST".equals(request.getMethod()) && PAGE_HIDDEN_PATH.equals(path);
    }

    private static boolean isCredentialTransitionCompletion(HttpServletRequest request, String path) {
        return "POST".equals(request.getMethod()) && CREDENTIAL_TRANSITION_COMPLETION_PATH.equals(path);
    }

    private static boolean isMfaRecoveryCompletion(HttpServletRequest request, String path) {
        return "POST".equals(request.getMethod()) && MFA_RECOVERY_COMPLETION_PATH.equals(path);
    }

    private static boolean isPublicPasswordReset(HttpServletRequest request, String path) {
        return "POST".equals(request.getMethod())
                && (PASSWORD_RESET_REQUEST_PATH.equals(path) || PASSWORD_RESET_COMPLETION_PATH.equals(path));
    }

    private static boolean isEmailChangeVerification(HttpServletRequest request, String path) {
        return "POST".equals(request.getMethod()) && EMAIL_CHANGE_VERIFICATION_PATH.matcher(path).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        Authentication authentication = contexts.getContext().getAuthentication();
        // Unauthenticated requests and machine callers are left to the authorisation rules, which
        // refuse both on /api/**. Only a CRM user's session has current state to check.
        if (!(authentication instanceof CrmCallerAuthentication caller)
                || !(caller.getPrincipal() instanceof SessionIdentity session)) {
            chain.doFilter(request, response);
            return;
        }

        boolean userInitiated = "true".equals(request.getHeader(USER_INITIATED_HEADER));
        AuthorizationDecision decision;
        try {
            decision = authorizationChecks.check(session, new SessionActivity(true, userInitiated), CorrelationId.fresh());
        } catch (RuntimeException unavailable) {
            // Class name only: a database exception message can quote bound values.
            log.error("Current-state authorisation check failed; refusing the request: {}",
                    unavailable.getClass().getSimpleName());
            problems.writeUnavailable(response);
            return;
        }

        if (!decision.granted()) {
            if (decision.denialReason().concernsSession()) {
                problems.writeUnauthorized(response);
            } else if (decision.denialReason() == DenialReason.CREDENTIAL_TRANSITION_ACTIVE) {
                // The one refusal the caller can act on themselves, so it is the one that names itself.
                problems.writeCredentialTransitionPending(response);
            } else {
                problems.writeForbidden(response);
            }
            return;
        }

        SecurityContext context = contexts.createEmptyContext();
        context.setAuthentication(new CrmCallerAuthentication(
                new Actor(decision.userId(), decision.role(), session),
                caller.getName(),
                (Jwt) caller.getCredentials(),
                caller.getAuthorities()));
        contexts.setContext(context);
        chain.doFilter(request, response);
    }
}
