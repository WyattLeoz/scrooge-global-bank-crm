package com.scrooge.crm.clientrequest.infrastructure.audit;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "crm.client-request.audit.enabled", havingValue = "true")
public class AuditEventBridgeConfig {

    @Bean(destroyMethod = "close")
    EventBridgeClient caseAuditEventBridgeClient(AuditPublishingProperties properties) {
        return EventBridgeClient.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build();
    }
}
