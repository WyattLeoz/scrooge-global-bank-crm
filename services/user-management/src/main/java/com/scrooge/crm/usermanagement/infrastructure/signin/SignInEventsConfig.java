package com.scrooge.crm.usermanagement.infrastructure.signin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;

/**
 * The SQS client for the sign-in-events queue. Present only when
 * {@code crm.signin-events.queue-url} (env {@code CRM_SIGNIN_EVENTS_QUEUE_URL}) is set, so an
 * environment without Cognito's sign-in log starts without one.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnExpression(SignInEventsConfig.ENABLED)
public class SignInEventsConfig {

    static final String ENABLED = "'${crm.signin-events.queue-url:}'.trim() != ''";

    @Bean(destroyMethod = "close")
    SqsClient signInEventsSqsClient(@Value("${crm.signin-events.region}") String region) {
        return SqsClient.builder()
                .region(Region.of(region))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build();
    }
}
