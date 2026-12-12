package com.scrooge.crm.meetingcopilot.infrastructure.connector;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The {@link RestClient} every provider call goes through (Google's OAuth token endpoints and the Gmail and
 * Calendar APIs), as a bean so a test can bind a mock server to it. Short timeouts: the shared
 * builder's read timeout is sized for a model call, and a provider that does not answer in seconds should
 * read as "unavailable" rather than hold a chat turn open.
 */
@Configuration
public class ConnectorRestClientConfig {

    public static final String PROVIDER = "providerRestClient";

    @Bean(PROVIDER)
    RestClient providerRestClient(RestClient.Builder builder) {
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(8));
        return builder.clone().requestFactory(requestFactory).build();
    }
}
