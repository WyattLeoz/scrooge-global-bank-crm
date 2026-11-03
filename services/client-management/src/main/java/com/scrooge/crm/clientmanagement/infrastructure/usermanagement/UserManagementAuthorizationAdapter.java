package com.scrooge.crm.clientmanagement.infrastructure.usermanagement;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDenialReason;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDependencyException;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationFailureReason;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.infrastructure.resilience.CircuitBreakerConfiguration;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpTimeoutException;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class UserManagementAuthorizationAdapter implements CurrentUserAuthorizationPort {

    static final String CLIENT_REGISTRATION_ID = "user-management";
    static final String MACHINE_PRINCIPAL = "client-management-service";
    private final RestClient restClient;
    private final CircuitBreaker breaker;

    public UserManagementAuthorizationAdapter(
        @Qualifier("userManagementRestClient") RestClient restClient,
        CircuitBreakerRegistry breakers
    ) {
        this.restClient = restClient;
        this.breaker = breakers.circuitBreaker(CircuitBreakerConfiguration.USER_MANAGEMENT);
    }

    /** An open breaker fails at once, without calling User Management, and the caller turns it into 503. */
    @Override
    public AuthorizationDecision check(AuthorizationCheck check) {
        try {
            return breaker.executeSupplier(() -> request(check));
        } catch (CallNotPermittedException exception) {
            throw new AuthorizationDependencyException(AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE, exception);
        }
    }

    private AuthorizationDecision request(AuthorizationCheck check) {
        try {
            AuthorizationCheckResponse response = restClient.post()
                .uri("/internal/v1/authorization-checks")
                .attributes(clientRegistrationId(CLIENT_REGISTRATION_ID))
                .attributes(principal(MACHINE_PRINCIPAL))
                .body(new AuthorizationCheckRequest(
                    check.subject(),
                    check.originJti(),
                    check.authTime(),
                    check.activityEligible(),
                    check.userInitiated()
                ))
                .retrieve()
                .body(AuthorizationCheckResponse.class);
            if (response == null) {
                throw new IllegalArgumentException("Authorization response body is required");
            }
            return response.toDecision();
        } catch (IllegalArgumentException exception) {
            throw new AuthorizationDependencyException(AuthorizationFailureReason.INVALID_RESPONSE, exception);
        } catch (ResourceAccessException exception) {
            AuthorizationFailureReason reason = causedByTimeout(exception)
                ? AuthorizationFailureReason.DEPENDENCY_TIMEOUT
                : AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE;
            throw new AuthorizationDependencyException(reason, exception);
        } catch (RestClientException exception) {
            AuthorizationFailureReason reason = causedBy(exception, HttpMessageConversionException.class)
                ? AuthorizationFailureReason.INVALID_RESPONSE
                : AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE;
            throw new AuthorizationDependencyException(reason, exception);
        } catch (OAuth2AuthorizationException exception) {
            AuthorizationFailureReason reason = causedByTimeout(exception)
                ? AuthorizationFailureReason.DEPENDENCY_TIMEOUT
                : AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE;
            throw new AuthorizationDependencyException(reason, exception);
        }
    }

    private boolean causedByTimeout(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof HttpTimeoutException || current instanceof java.net.SocketTimeoutException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean causedBy(Throwable failure, Class<? extends Throwable> type) {
        Throwable current = failure;
        while (current != null) {
            if (type.isInstance(current)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private record AuthorizationCheckRequest(
        String subject,
        String originJti,
        Instant authTime,
        boolean activityEligible,
        boolean userInitiated
    ) {
    }

    private record AuthorizationCheckResponse(
        boolean granted,
        UUID userId,
        UserRole role,
        UserAccountStatus accountStatus,
        AuthorizationDenialReason denialReason,
        Instant checkedAt
    ) {

        AuthorizationDecision toDecision() {
            return new AuthorizationDecision(granted, userId, role, accountStatus, denialReason, checkedAt);
        }
    }
}
