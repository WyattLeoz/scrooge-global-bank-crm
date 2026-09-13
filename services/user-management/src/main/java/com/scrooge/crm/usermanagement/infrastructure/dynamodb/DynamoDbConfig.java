package com.scrooge.crm.usermanagement.infrastructure.dynamodb;

import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;

/**
 * The client for the final audit store.
 *
 * <p>Breaks the convention that typed configuration lives in {@code infrastructure/config/}.
 * Reason: the bean's type is {@link DynamoDbClient}, and the layering rule confines DynamoDB
 * types to this package. Putting the factory method in {@code infrastructure/config/} would
 * require the AWS import there, which is the stricter rule of the two. {@link AuditProperties}
 * stays in {@code config} because it holds only JDK types.
 */
@Configuration(proxyBeanMethods = false)
public class DynamoDbConfig {

    /**
     * A synchronous client, matching the {@code netty-nio-client} exclusion in the POM.
     *
     * <p>{@link ConditionalOnMissingBean} does <b>not</b> let an imported test configuration
     * substitute this client: the condition is evaluated while the application's own
     * configuration is parsed, before a test's {@code @Import} registers anything, so both
     * clients would exist. A test pointed at a local emulator supplies a differently named
     * {@code @Primary} client with fixture credentials instead, as {@code DynamoDbAuditAdapterIT}
     * does. This client is then built but never called, so the task-role credential chain is
     * never resolved.
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(DynamoDbClient.class)
    public DynamoDbClient dynamoDbClient(AuditProperties audit) {
        DynamoDbClientBuilder builder = DynamoDbClient.builder()
                .region(Region.of(audit.region()))
                // The ECS task role, resolved through the container-credentials endpoint.
                // Never a static access key: the conventions forbid one in any application
                // file, image or environment variable, and tests supply their own client.
                .credentialsProvider(DefaultCredentialsProvider.create())
                .overrideConfiguration(override -> override
                        .apiCallAttemptTimeout(AuditProperties.MAX_DELIVERY_CALL)
                        .apiCallTimeout(AuditProperties.MAX_DELIVERY_CALL)
                        // The outbox owns the retry budget. Leaving the SDK's default strategy
                        // in place would turn the confirmed three attempts into nine physical
                        // calls and make the attempt count recorded against each audit event
                        // untrue - and that count is what an operator reads when deciding
                        // whether a failed event is worth redriving.
                        .retryStrategy(AwsRetryStrategy.doNotRetry()));

        if (audit.endpointOverride() != null) {
            builder.endpointOverride(audit.endpointOverride());
        }
        return builder.build();
    }
}
