package com.scrooge.crm.accountmanagement.infrastructure.http;

import com.scrooge.crm.accountmanagement.infrastructure.config.IntegrationProperties;
import java.net.http.HttpClient;
import org.springframework.context.annotation.*;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class HttpIntegrationConfig {
	@Bean
	RestClient.Builder restClientBuilder(IntegrationProperties p) {
		var f = new JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(p.connectTimeout()).build());
		f.setReadTimeout(p.readTimeout());
		return RestClient.builder().requestFactory(f);
	}
}
