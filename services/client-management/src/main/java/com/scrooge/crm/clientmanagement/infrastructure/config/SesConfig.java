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
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.SesV2ClientBuilder;

@Configuration
@EnableConfigurationProperties(SesProperties.class)
public class SesConfig {

    @Bean
    @ConditionalOnMissingBean
    public SesV2Client sesV2Client(SesProperties properties) {
        SesV2ClientBuilder builder = SesV2Client.builder()
            .region(Region.of(properties.region()))
            .httpClientBuilder(UrlConnectionHttpClient.builder());

        if (properties.endpointUrl() != null && !properties.endpointUrl().isBlank()) {
            builder.endpointOverride(URI.create(properties.endpointUrl()))
                .credentialsProvider(StaticCredentialsProvider.create(
                    AwsBasicCredentials.create("local-test-key", "local-test-secret")
                ));
        } else {
            builder.credentialsProvider(DefaultCredentialsProvider.create());
        }

        return builder.build();
    }
}
