package com.scrooge.crm.accountmanagement.infrastructure.http;

import com.scrooge.crm.accountmanagement.infrastructure.config.IntegrationProperties;
import java.net.http.HttpClient;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2ClientCredentialsGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.client.web.client.RequestAttributePrincipalResolver;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;

@Configuration
@Profile("!local")
public class HttpIntegrationConfig {
	@Bean
	RestClient.Builder restClientBuilder(IntegrationProperties properties) {
		return RestClient.builder().requestFactory(requestFactory(properties));
	}

	@Bean
	OAuth2AuthorizedClientService authorizedClientService(ClientRegistrationRepository registrations) {
		return new InMemoryOAuth2AuthorizedClientService(registrations);
	}

	@Bean
	OAuth2AccessTokenResponseClient<OAuth2ClientCredentialsGrantRequest> clientCredentialsTokenResponseClient(
			IntegrationProperties properties) {
		RestClient tokenClient = RestClient.builder().requestFactory(requestFactory(properties))
				.configureMessageConverters(
						converters -> converters.disableDefaults().addCustomConverter(new FormHttpMessageConverter())
								.addCustomConverter(new OAuth2AccessTokenResponseHttpMessageConverter()))
				.defaultStatusHandler(new OAuth2ErrorResponseErrorHandler()).build();
		var responseClient = new RestClientClientCredentialsTokenResponseClient();
		responseClient.setRestClient(tokenClient);
		return responseClient;
	}

	@Bean
	OAuth2AuthorizedClientManager authorizedClientManager(ClientRegistrationRepository registrations,
			OAuth2AuthorizedClientService authorizedClients,
			OAuth2AccessTokenResponseClient<OAuth2ClientCredentialsGrantRequest> tokenResponseClient) {
		var provider = OAuth2AuthorizedClientProviderBuilder.builder()
				.clientCredentials(configurer -> configurer.accessTokenResponseClient(tokenResponseClient)).build();
		var manager = new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
		manager.setAuthorizedClientProvider(provider);
		return manager;
	}

	@Bean
	@Qualifier("userManagementRestClient")
	RestClient userManagementRestClient(OAuth2AuthorizedClientManager manager, IntegrationProperties properties) {
		return oauthClient(manager, properties.userBaseUrl().toString(), properties);
	}

	@Bean
	@Qualifier("clientManagementRestClient")
	RestClient clientManagementRestClient(OAuth2AuthorizedClientManager manager, IntegrationProperties properties) {
		return oauthClient(manager, properties.clientBaseUrl().toString(), properties);
	}

	@Bean
	@Qualifier("auditManagementRestClient")
	RestClient auditManagementRestClient(OAuth2AuthorizedClientManager manager, IntegrationProperties properties) {
		return oauthClient(manager, properties.userBaseUrl().toString(), properties);
	}

	private RestClient oauthClient(OAuth2AuthorizedClientManager manager, String baseUrl,
			IntegrationProperties properties) {
		var oauth = new OAuth2ClientHttpRequestInterceptor(manager);
		oauth.setPrincipalResolver(new RequestAttributePrincipalResolver());
		return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory(properties))
				.requestInterceptor(oauth).build();
	}

	private JdkClientHttpRequestFactory requestFactory(IntegrationProperties properties) {
		var httpClient = HttpClient.newBuilder().connectTimeout(properties.connectTimeout()).build();
		var requestFactory = new JdkClientHttpRequestFactory(httpClient);
		requestFactory.setReadTimeout(properties.readTimeout());
		return requestFactory;
	}
}
