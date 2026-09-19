package com.scrooge.crm.clientmanagement.infrastructure.config;

import java.net.http.HttpClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(AccountManagementProperties.class)
public class AccountManagementConfig {

    @Bean
    @Qualifier("accountManagementRestClient")
    RestClient accountManagementRestClient(
        ObjectProvider<RestClient.Builder> builderProvider,
        OAuth2AuthorizedClientManager authorizedClientManager,
        AccountManagementProperties properties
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

    private JdkClientHttpRequestFactory requestFactory(AccountManagementProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(properties.timeout())
            .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.timeout());
        return requestFactory;
    }
}
