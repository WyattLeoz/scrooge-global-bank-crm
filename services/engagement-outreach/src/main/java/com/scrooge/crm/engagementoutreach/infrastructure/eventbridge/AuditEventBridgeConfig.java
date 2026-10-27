package com.scrooge.crm.engagementoutreach.infrastructure.eventbridge;

import com.scrooge.crm.engagementoutreach.infrastructure.config.IntegrationProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "crm.outreach.audit-eventbridge-enabled", havingValue = "true")
public class AuditEventBridgeConfig {
    @Bean(destroyMethod = "close")
    EventBridgeClient auditEventBridgeClient(@Value("${AWS_REGION}") String region) {
        return EventBridgeClient.builder().region(Region.of(region)).build();
    }

    @Bean
    AuditSubscriberFactory eventBridgeAuditSubscriberFactory(EventBridgeClient client,
            @Value("${CRM_AUDIT_EVENT_BUS_NAME}") String bus, IntegrationProperties integration) {
        if (bus.isBlank()) throw new IllegalArgumentException("audit event bus is required");
        return () -> new EventBridgeAuditSubscriber(client, bus, integration.legalEntityId());
    }

    public interface AuditSubscriberFactory {
        EventBridgeAuditSubscriber create();
    }
}
