package com.scrooge.crm.clientmanagement.infrastructure.security;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.security.CurrentSessionRejectedException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionReadAction;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

final class LiveUserAuthorizationFilter extends OncePerRequestFilter {

    private static final String USER_INITIATED_HEADER = "X-CRM-User-Initiated";

    /** The one client change an Admin makes (GDPR erasure); every other client mutation is an Agent's. */
    private static final Pattern CLIENT_ERASURE = Pattern.compile("^/api/v1/clients/[^/]+/erasure$");
    private static final Pattern CLIENT_TRANSACTIONS =
        Pattern.compile("^/api/v1/clients/([^/]+)/transactions$");
    private static final Pattern ACCOUNT_TRANSACTIONS =
        Pattern.compile("^/api/v1/accounts/([^/]+)/transactions$");
    private static final Pattern TRANSACTION_DETAIL =
        Pattern.compile("^/api/v1/transactions/([^/]+)$");

    private final ClientOperationAuthorizationService authorization;
    private final SecurityProblemHandler problemHandler;
    private final TransactionReadAuditRecorder transactionReadAudit;

    LiveUserAuthorizationFilter(
        ClientOperationAuthorizationService authorization,
        SecurityProblemHandler problemHandler,
        TransactionReadAuditRecorder transactionReadAudit
    ) {
        this.authorization = authorization;
        this.problemHandler = problemHandler;
        this.transactionReadAudit = transactionReadAudit;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(path.equals("/api") || path.startsWith("/api/"));
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        if (current == null || !(current.getPrincipal() instanceof AccessTokenIdentity identity)) {
            filterChain.doFilter(request, response);
            return;
        }

        try {
            boolean reassignment = "POST".equals(request.getMethod()) &&
                (request.getContextPath() + "/api/v1/client-reassignments").equals(request.getRequestURI());
            boolean erasure = "POST".equals(request.getMethod()) && CLIENT_ERASURE.matcher(
                request.getRequestURI().substring(request.getContextPath().length())).matches();
            Actor actor = reassignment ? authorization.authorizeReassignment(identity,
                "true".equalsIgnoreCase(request.getHeader(USER_INITIATED_HEADER)),
                CorrelationIdFilter.correlationId(request)) : erasure ? authorization.authorizeErasure(identity,
                "true".equalsIgnoreCase(request.getHeader(USER_INITIATED_HEADER)),
                CorrelationIdFilter.correlationId(request)) : authorization.authorizeApiRequest(
                identity,
                "true".equalsIgnoreCase(request.getHeader(USER_INITIATED_HEADER)),
                CorrelationIdFilter.correlationId(request),
                "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod())
            );
            var enriched = UsernamePasswordAuthenticationToken.authenticated(
                actor,
                current.getCredentials(),
                current.getAuthorities()
            );
            enriched.setDetails(current.getDetails());
            SecurityContextHolder.getContext().setAuthentication(enriched);
            filterChain.doFilter(request, response);
        } catch (CurrentSessionRejectedException exception) {
            problemHandler.currentSessionRejected(request, response);
        } catch (ClientForbiddenException exception) {
            problemHandler.currentUserForbidden(request, response);
        } catch (DependencyUnavailableException exception) {
            recordTransactionReadDependencyFailure(request, identity);
            problemHandler.authorizationDependencyUnavailable(request, response);
        }
    }

    /**
     * A transaction read that cannot obtain its fresh User Management decision still fails closed,
     * but the authorization-dependency failure is durably captured as a transaction read so it is
     * not represented by generic authorization evidence alone.
     */
    private void recordTransactionReadDependencyFailure(HttpServletRequest request, AccessTokenIdentity identity) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String correlationId = CorrelationIdFilter.correlationId(request);
        Matcher client = CLIENT_TRANSACTIONS.matcher(path);
        Matcher account = ACCOUNT_TRANSACTIONS.matcher(path);
        Matcher detail = TRANSACTION_DETAIL.matcher(path);
        try {
            if (client.matches()) {
                transactionReadAudit.recordAuthorizationFailure(identity.subject(),
                    TransactionReadAction.TRANSACTIONS_LISTED, UUID.fromString(client.group(1)), null, null,
                    correlationId);
            } else if (account.matches()) {
                transactionReadAudit.recordAuthorizationFailure(identity.subject(),
                    TransactionReadAction.TRANSACTIONS_LISTED, null, UUID.fromString(account.group(1)), null,
                    correlationId);
            } else if (detail.matches()) {
                transactionReadAudit.recordAuthorizationFailure(identity.subject(),
                    TransactionReadAction.TRANSACTION_READ, null, null, UUID.fromString(detail.group(1)),
                    correlationId);
            }
        } catch (RuntimeException ignored) {
            // A malformed identifier is handled by the request-validation path; the dependency
            // failure still fails closed.
        }
    }
}
