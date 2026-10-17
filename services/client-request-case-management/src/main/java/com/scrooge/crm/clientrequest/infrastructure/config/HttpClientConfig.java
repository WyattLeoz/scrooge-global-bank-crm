package com.scrooge.crm.clientrequest.infrastructure.config;

import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** One short-timeout {@link RestClient} for Google and Client Management, so a hung dependency fails fast. */
@Configuration
public class HttpClientConfig {

    public static final String OUTBOUND = "outboundRestClient";

    @Bean(OUTBOUND)
    RestClient outboundRestClient() {
        JdkClientHttpRequestFactory requestFactory =
            new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build());
        requestFactory.setReadTimeout(Duration.ofSeconds(15));
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
