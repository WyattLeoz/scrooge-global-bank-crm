package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.http.HttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver;
import org.springframework.web.client.RestClient;

/**
 * HTTPS JSON client for the core-banking change stream. It authenticates with the dedicated
 * client-credentials machine identity registered as {@code core-banking-changes}; the client id,
 * client secret, token URI, and scope are supplied through the Spring OAuth2 client registration
 * (AWS Secrets Manager at runtime), never from request data. Built only when transactions are
 * imported from the change stream ({@code crm.transaction-import.source=api}).
 */
@ConditionalOnProperty(name = TransactionImportSource.PROPERTY, havingValue = TransactionImportSource.API)
@Configuration
@EnableConfigurationProperties(CoreBankingProperties.class)
public class CoreBankingConfig {

    @Bean
    @Qualifier("coreBankingRestClient")
    RestClient coreBankingRestClient(
        ObjectProvider<RestClient.Builder> builderProvider,
        OAuth2AuthorizedClientManager authorizedClientManager,
        CoreBankingProperties properties
    ) {
        OAuth2ClientHttpRequestInterceptor oauth = new OAuth2ClientHttpRequestInterceptor(authorizedClientManager);
        oauth.setPrincipalResolver(new RequestAttributePrincipalResolver());

        RestClient.Builder builder = builderProvider.getIfAvailable(RestClient::builder);
        return builder.clone()
            .baseUrl(properties.baseUrl().toString())
            .requestFactory(requestFactory(properties))
            .requestInterceptor(oauth)
            .build();
    }

    private JdkClientHttpRequestFactory requestFactory(CoreBankingProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(properties.timeout())
            .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.timeout());
        return requestFactory;
    }
}
