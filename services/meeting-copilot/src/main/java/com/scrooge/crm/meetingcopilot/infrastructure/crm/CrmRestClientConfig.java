package com.scrooge.crm.meetingcopilot.infrastructure.crm;

import com.scrooge.crm.meetingcopilot.infrastructure.config.CrmProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * One {@link RestClient} per CRM service, each carrying the caller's bearer
 * token ({@link CallerBearerTokenInterceptor}) and a short timeout. Beans
 * rather than adapter-built clients so a test can hand an adapter a client
 * bound to a mock server, and so the timeout is not the LLM's (the shared
 * builder's read timeout is sized for a model call, not a CRM lookup).
 *
 * <p>The access check fails closed on a timeout, so this is deliberately
 * short: a hung CRM must not hold a chat request open.
 */
@Configuration
class CrmRestClientConfig {

    static final String CLIENT_MANAGEMENT = "clientManagementRestClient";
    static final String ACCOUNT_MANAGEMENT = "accountManagementRestClient";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(8);

    @Bean(CLIENT_MANAGEMENT)
    RestClient clientManagementRestClient(RestClient.Builder builder, CrmProperties properties) {
        return create(builder, properties.clientManagementBaseUrl());
    }

    @Bean(ACCOUNT_MANAGEMENT)
    RestClient accountManagementRestClient(RestClient.Builder builder, CrmProperties properties) {
        return create(builder, properties.accountManagementBaseUrl());
    }

    private static RestClient create(RestClient.Builder builder, String baseUrl) {
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return builder.clone()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .requestInterceptor(new CallerBearerTokenInterceptor())
                .build();
    }
}
