package com.scrooge.crm.documentverification.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import software.amazon.awssdk.core.client.config.ClientOverrideConfiguration;
import software.amazon.awssdk.core.retry.RetryPolicy;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.textract.TextractClient;
import software.amazon.awssdk.services.sagemakerruntime.SageMakerRuntimeClient;

@Configuration @Profile("!dev")
public class AwsConfig {
    private ClientOverrideConfiguration timeout(int seconds) {
        return ClientOverrideConfiguration.builder().apiCallTimeout(Duration.ofSeconds(seconds))
            .apiCallAttemptTimeout(Duration.ofSeconds(seconds)).retryPolicy(RetryPolicy.none()).build();
    }
    private UrlConnectionHttpClient.Builder http(int seconds) {
        return UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(3)).socketTimeout(Duration.ofSeconds(seconds));
    }
    @Bean S3Client s3(@Value("${AWS_REGION}") String region) {
        return S3Client.builder().region(Region.of(region)).overrideConfiguration(timeout(15)).httpClientBuilder(http(12)).build();
    }
    @Bean TextractClient textract(@Value("${AWS_REGION}") String region) {
        return TextractClient.builder().region(Region.of(region)).overrideConfiguration(timeout(35)).httpClientBuilder(http(30)).build();
    }
    @Bean SageMakerRuntimeClient runtime(@Value("${AWS_REGION}") String region) {
        return SageMakerRuntimeClient.builder().region(Region.of(region)).overrideConfiguration(timeout(75)).httpClientBuilder(http(70)).build();
    }
}
