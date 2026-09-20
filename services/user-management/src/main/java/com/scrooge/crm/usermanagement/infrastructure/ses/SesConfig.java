package com.scrooge.crm.usermanagement.infrastructure.ses;

import com.scrooge.crm.usermanagement.infrastructure.config.NotificationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sesv2.SesV2Client;

@Configuration(proxyBeanMethods = false)
public class SesConfig {
    @Bean(destroyMethod = "close")
    SesV2Client sesV2Client(NotificationProperties properties) {
        return SesV2Client.builder().region(Region.of(properties.region())).credentialsProvider(DefaultCredentialsProvider.create())
                .overrideConfiguration(config -> config.retryStrategy(AwsRetryStrategy.doNotRetry())).build();
    }
}
