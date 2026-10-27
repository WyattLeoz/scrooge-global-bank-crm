package com.scrooge.crm.usermanagement.infrastructure.eventbridge;

import com.scrooge.crm.usermanagement.infrastructure.config.AuditEventBusProperties;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;

/** EventBridge client for deployed audit publishing. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "crm.audit-event-bus.name")
@EnableConfigurationProperties(AuditEventBusProperties.class)
public class EventBridgeConfig {

    @Bean(destroyMethod = "close")
    EventBridgeClient auditEventBridgeClient(AuditEventBusProperties properties) {
        return EventBridgeClient.builder()
                .region(Region.of(properties.region()))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .overrideConfiguration(override -> override
                        .apiCallAttemptTimeout(AuditProperties.MAX_DELIVERY_CALL)
                        .apiCallTimeout(AuditProperties.MAX_DELIVERY_CALL)
                        .retryStrategy(AwsRetryStrategy.doNotRetry()))
                .build();
    }
}
