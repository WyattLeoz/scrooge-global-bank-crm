package com.scrooge.crm.clientrequest.infrastructure.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * One short-timeout {@link RestClient} for Google, Client Management and Vexa, so a hung dependency fails
 * fast. It speaks HTTP/1.1: over plain HTTP (Vexa, at {@code http://vexa.crm.local:8056}) the JDK client
 * would otherwise ask to upgrade to HTTP/2 ({@code Upgrade: h2c}), which Vexa's uvicorn rejects, dropping
 * the request body, so every {@code POST /bots} failed.
 */
@Configuration
public class HttpClientConfig {

    public static final String OUTBOUND = "outboundRestClient";

    @Bean(OUTBOUND)
    RestClient outboundRestClient() {
        HttpClient client = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(client);
        requestFactory.setReadTimeout(Duration.ofSeconds(15));
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
