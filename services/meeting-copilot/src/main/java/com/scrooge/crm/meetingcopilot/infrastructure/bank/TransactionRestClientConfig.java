package com.scrooge.crm.meetingcopilot.infrastructure.bank;

import com.scrooge.crm.meetingcopilot.infrastructure.config.TransactionProperties;
import java.net.http.HttpClient;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The two {@link RestClient}s the transaction source needs, as beans rather than adapter-built clients so
 * a test can hand the adapter a client bound to a mock server (same reasoning as {@code CrmRestClientConfig}),
 * and so their timeouts are short: the shared builder's read timeout is sized for a model call.
 */
@Configuration
class TransactionRestClientConfig {

    static final String TRANSACTIONS = "transactionRestClient";
    static final String TOKEN = "transactionTokenRestClient";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(8);

    @Bean(TRANSACTIONS)
    RestClient transactionRestClient(RestClient.Builder builder, TransactionProperties properties) {
        RestClient.Builder timed = withTimeouts(builder);
        return properties.isConfigured() ? timed.baseUrl(properties.baseUrl()).build() : timed.build();
    }

    @Bean(TOKEN)
    RestClient transactionTokenRestClient(RestClient.Builder builder) {
        return withTimeouts(builder).build();
    }

    private static RestClient.Builder withTimeouts(RestClient.Builder builder) {
        JdkClientHttpRequestFactory requestFactory =
                new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build());
        requestFactory.setReadTimeout(READ_TIMEOUT);
        return builder.clone().requestFactory(requestFactory);
    }
}
