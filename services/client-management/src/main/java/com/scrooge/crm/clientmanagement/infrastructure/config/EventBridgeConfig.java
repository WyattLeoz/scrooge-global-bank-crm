package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.URI;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.eventbridge.EventBridgeClient;

@Configuration
@EnableConfigurationProperties(BusinessEventProperties.class)
public class EventBridgeConfig {
    @Bean
    @ConditionalOnMissingBean
    EventBridgeClient eventBridgeClient(BusinessEventProperties properties) {
        var builder = EventBridgeClient.builder().httpClientBuilder(UrlConnectionHttpClient.builder());
        if (properties.region() != null && !properties.region().isBlank()) {
            builder.region(Region.of(properties.region()));
        }
        if (properties.endpointUrl() != null && !properties.endpointUrl().isBlank()) {
            builder.endpointOverride(URI.create(properties.endpointUrl()))
                .credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create("local-test-key", "local-test-secret")));
        } else {
            builder.credentialsProvider(DefaultCredentialsProvider.create());
        }
        return builder.build();
    }
}
