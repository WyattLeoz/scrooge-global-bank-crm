package com.scrooge.crm.engagementoutreach.infrastructure.erasure;

import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasureService;
import com.scrooge.crm.engagementoutreach.infrastructure.config.ClientErasureProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * The client erasure consumer and its SQS client. Present only when
 * {@code crm.outreach.client-erasure.queue-url} (env {@code CRM_CLIENT_ERASURE_QUEUE_URL}) is set,
 * so local runs and tests start without one.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression(ClientErasureConfig.ENABLED)
@EnableConfigurationProperties(ClientErasureProperties.class)
public class ClientErasureConfig {

    static final String ENABLED = "'${crm.outreach.client-erasure.queue-url:}'.trim() != ''";

    @Bean(destroyMethod = "close")
    SqsClient clientErasureSqsClient(@Value("${AWS_REGION}") String region) {
        return SqsClient.builder()
                .region(Region.of(region))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build();
    }

    @Bean
    ClientErasureConsumer clientErasureConsumer(SqsClient clientErasureSqsClient, ClientErasureProperties properties,
            ClientErasureService erasures) {
        return new ClientErasureConsumer(clientErasureSqsClient, properties, erasures);
    }
}
