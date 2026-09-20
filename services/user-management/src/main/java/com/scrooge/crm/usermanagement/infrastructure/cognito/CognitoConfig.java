package com.scrooge.crm.usermanagement.infrastructure.cognito;

import com.scrooge.crm.usermanagement.infrastructure.config.IdentityProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClientBuilder;

/**
 * The Cognito administrative client.
 *
 * <p>Lives here rather than in {@code infrastructure/config/} for the same reason as
 * {@code DynamoDbConfig}: the bean's type is a Cognito SDK type, and the layering rule confines
 * those to this package.
 */
@Configuration(proxyBeanMethods = false)
public class CognitoConfig {

    /**
     * A synchronous client, matching the {@code netty-nio-client} exclusion in the POM. Building it
     * contacts nothing, so a context without AWS access still starts.
     *
     * <p>{@link ConditionalOnMissingBean} does <b>not</b> let an imported test configuration replace
     * this client; tests replace the port instead, with a differently named {@code @Primary} bean.
     */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean(CognitoIdentityProviderClient.class)
    public CognitoIdentityProviderClient cognitoIdentityProviderClient(IdentityProperties identity) {
        CognitoIdentityProviderClientBuilder builder = CognitoIdentityProviderClient.builder()
                .region(Region.of(identity.region()))
                // The ECS task role, resolved through the container-credentials endpoint. Never a
                // static access key in any application file, image or environment variable.
                .credentialsProvider(DefaultCredentialsProvider.create())
                .overrideConfiguration(override -> override
                        .apiCallAttemptTimeout(IdentityProperties.MAX_PROVIDER_CALL)
                        .apiCallTimeout(IdentityProperties.MAX_PROVIDER_CALL)
                        // The outbox owns retries. SDK retries would multiply physical calls per
                        // recorded attempt and break the batch-fits-its-claim calculation.
                        .retryStrategy(AwsRetryStrategy.doNotRetry()));

        if (identity.endpointOverride() != null) {
            builder.endpointOverride(identity.endpointOverride());
        }
        return builder.build();
    }
}
