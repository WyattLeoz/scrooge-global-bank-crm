package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import com.scrooge.crm.clientmanagement.domain.promotion.PromotionIntentPort;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.infrastructure.config.UserManagementProperties;
import java.net.http.HttpClient;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Uses the same validated Root bearer; neither OAuth credentials nor raw user profiles are requested. */
@Component
public class DelegatedPromotionIntentAdapter implements PromotionIntentPort {
    private final RestClient client;
    public DelegatedPromotionIntentAdapter(UserManagementProperties properties) {
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(properties.timeout())
                .followRedirects(HttpClient.Redirect.NEVER).build());
        factory.setReadTimeout(properties.timeout());
        client = RestClient.builder().baseUrl(properties.baseUrl().toString()).requestFactory(factory).build();
    }

    @Override
    public PromotionIntent current(UUID agent) {
        try {
            var attributes = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
            String bearer = attributes.getRequest().getHeader(HttpHeaders.AUTHORIZATION);
            var response = client.get().uri("/api/v1/users/{id}/promotion-transitions/current", agent)
                    .header(HttpHeaders.AUTHORIZATION, bearer).retrieve().body(Current.class);
            if (response == null || response.transition() == null) throw new IllegalArgumentException("No promotion intent");
            return new PromotionIntent(response.targetRole(), response.transition().transitionId(), response.transition().targetUserId(), response.transition().status(), response.transition().transferTargetAgentId(), response.transition().transferOperationId());
        } catch (RuntimeException failure) {
            throw new DependencyUnavailableException("Promotion authorization");
        }
    }
    record Current(String targetRole, Transition transition) {}
    record Transition(UUID transitionId, UUID targetUserId, String status, UUID transferTargetAgentId, UUID transferOperationId) {}
}
