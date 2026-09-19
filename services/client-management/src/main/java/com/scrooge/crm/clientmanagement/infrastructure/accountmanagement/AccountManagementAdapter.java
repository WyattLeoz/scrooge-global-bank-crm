package com.scrooge.crm.clientmanagement.infrastructure.accountmanagement;

import static org.springframework.security.oauth2.client.web.client.RequestAttributeClientRegistrationIdResolver.clientRegistrationId;
import static org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver.principal;

import com.scrooge.crm.clientmanagement.domain.AccountManagementPort;
import com.scrooge.crm.clientmanagement.domain.AccountSummary;
import com.scrooge.crm.clientmanagement.domain.DependencyUnavailableException;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class AccountManagementAdapter implements AccountManagementPort {

    static final String CLIENT_REGISTRATION_ID = "account-management";
    static final String MACHINE_PRINCIPAL = "client-management-service";
    private final RestClient restClient;

    public AccountManagementAdapter(@Qualifier("accountManagementRestClient") RestClient restClient) {
        this.restClient = restClient;
    }

    @Override
    public AccountSummary getAccountSummary(UUID clientId, String legalEntityId) {
        try {
            ClientAccountSummaryResponse response = restClient.get()
                .uri("/internal/v1/client-account-summaries/{clientId}", clientId)
                .header("X-Legal-Entity-ID", legalEntityId)
                .attributes(clientRegistrationId(CLIENT_REGISTRATION_ID))
                .attributes(principal(MACHINE_PRINCIPAL))
                .retrieve()
                .body(ClientAccountSummaryResponse.class);

            if (response == null) {
                throw new DependencyUnavailableException("Account Management");
            }
            return new AccountSummary(response.clientId(), response.activeAccountCount());
        } catch (ResourceAccessException exception) {
            throw new DependencyUnavailableException("Account Management", exception);
        } catch (RestClientException | OAuth2AuthorizationException exception) {
            throw new DependencyUnavailableException("Account Management", exception);
        }
    }

    public record ClientAccountSummaryResponse(
        UUID clientId,
        int activeAccountCount
    ) {}
}
