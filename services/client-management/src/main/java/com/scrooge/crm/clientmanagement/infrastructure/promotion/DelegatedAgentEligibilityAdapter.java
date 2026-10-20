package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import com.scrooge.crm.clientmanagement.domain.promotion.AgentEligibilityPort;
import com.scrooge.crm.clientmanagement.domain.promotion.ClientOwnershipTargetIneligibleException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.infrastructure.config.UserManagementProperties;
import java.net.http.HttpClient;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Uses the forwarded Root bearer to read the target's current role and status; never trusts a payload. */
@Component
public class DelegatedAgentEligibilityAdapter implements AgentEligibilityPort {

    private final RestClient client;

    public DelegatedAgentEligibilityAdapter(UserManagementProperties properties) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(properties.timeout())
                .followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(properties.timeout());
        client = RestClient.builder().baseUrl(properties.baseUrl().toString()).requestFactory(factory).build();
    }

    @Override
    public void assertEligibleTarget(UUID targetUserId) {
        User target;
        try {
            var attributes = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
            String bearer = attributes.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
            target = client.get().uri("/api/v1/users/{id}", targetUserId)
                    .header(HttpHeaders.AUTHORIZATION, bearer).retrieve().body(User.class);
        } catch (HttpClientErrorException.NotFound notFound) {
            throw new ClientOwnershipTargetIneligibleException();
        } catch (RuntimeException failure) {
            throw new DependencyUnavailableException("User Management");
        }
        if (target == null || !"AGENT".equals(target.role()) || !"ACTIVE".equals(target.status())) {
            throw new ClientOwnershipTargetIneligibleException();
        }
    }

    record User(String role, String status) {}
}
