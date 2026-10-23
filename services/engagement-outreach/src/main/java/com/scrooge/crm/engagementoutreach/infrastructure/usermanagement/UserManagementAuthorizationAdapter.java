package com.scrooge.crm.engagementoutreach.infrastructure.usermanagement;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationDecision;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationPort;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationRequest;
import com.scrooge.crm.engagementoutreach.domain.access.AuthorizationUnavailableException;
import com.scrooge.crm.engagementoutreach.domain.access.CallerIdentity;
import com.scrooge.crm.engagementoutreach.domain.access.DenialReason;
import com.scrooge.crm.engagementoutreach.domain.access.Role;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.DependencyFailure;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.IntegrationClients;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResiliencePolicy;
import com.scrooge.crm.engagementoutreach.infrastructure.integration.ResilientCall;
import java.time.Instant;
import java.util.UUID;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Asks User Management who the caller is, on every request (ADR 0001): the same
 * {@code POST /internal/v1/authorization-checks} contract client-management uses. Connect 100 ms,
 * read 250 ms, no retry, a circuit breaker and a bulkhead. Anything but a clear answer is
 * {@link AuthorizationUnavailableException} (503); nothing is cached and nothing falls back to "granted".
 */
public final class UserManagementAuthorizationAdapter implements AuthorizationPort {

    private final RestClient client;
    private final ResilientCall guard;

    public UserManagementAuthorizationAdapter(IntegrationClients clients) {
        this(clients, ResiliencePolicy.userManagementAuthorization());
    }

    UserManagementAuthorizationAdapter(IntegrationClients clients, ResiliencePolicy policy) {
        this.client = clients.userManagement(policy);
        this.guard = new ResilientCall(policy);
    }

    @Override
    public AuthorizationDecision authorize(AuthorizationRequest request) {
        try {
            return guard.call(() -> check(request));
        } catch (DependencyFailure e) {
            throw new AuthorizationUnavailableException("User Management authorization unavailable", e);
        }
    }

    ResilientCall guard() {
        return guard;
    }

    private AuthorizationDecision check(AuthorizationRequest request) {
        CheckResponse response;
        try {
            response = client.post()
                    .uri("/internal/v1/authorization-checks")
                    .attributes(clientRegistrationId(IntegrationClients.AUTHORIZATION))
                    .attributes(principal(IntegrationClients.MACHINE_PRINCIPAL))
                    .body(new CheckRequest(request.subject(), request.originJti(), request.authTime(), true,
                            request.userInitiated()))
                    .retrieve()
                    .body(CheckResponse.class);
        } catch (RestClientException | OAuth2AuthorizationException e) {
            throw new DependencyFailure("authorization-checks failed", e);
        }
        if (response == null) {
            throw new DependencyFailure("authorization-checks returned no body");
        }
        if (response.granted()) {
            if (response.userId() == null || response.role() == null) {
                throw new DependencyFailure("authorization-checks granted without a user or role");
            }
            return new AuthorizationDecision.Granted(new CallerIdentity(response.userId().toString(), response.role()));
        }
        // A denial with an unknown reason is still a denial, never a grant.
        return new AuthorizationDecision.Denied(response.denialReason() == null
                ? DenialReason.ACCOUNT_NOT_ACTIVE : response.denialReason());
    }

    private record CheckRequest(String subject, String originJti, Instant authTime, boolean activityEligible,
            boolean userInitiated) {
    }

    private record CheckResponse(boolean granted, UUID userId, Role role, String accountStatus,
            DenialReason denialReason, Instant checkedAt) {
    }
}
