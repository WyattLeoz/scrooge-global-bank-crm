package com.scrooge.crm.usermanagement.infrastructure.secretsmanager;

import com.scrooge.crm.usermanagement.infrastructure.config.VerificationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.secretsmanager.SecretsManagerClient;

@Configuration(proxyBeanMethods = false)
public class SecretsManagerConfig {
    @Bean(destroyMethod = "close")
    SecretsManagerClient secretsManagerClient(VerificationProperties properties) {
        return SecretsManagerClient.builder().region(Region.of(properties.region()))
                .credentialsProvider(DefaultCredentialsProvider.create())
                .overrideConfiguration(config -> config.retryStrategy(AwsRetryStrategy.doNotRetry())).build();
    }
}
