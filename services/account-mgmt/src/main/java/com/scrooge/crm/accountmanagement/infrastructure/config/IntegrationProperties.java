package com.scrooge.crm.accountmanagement.infrastructure.config;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("crm.integration")
public record IntegrationProperties(URI userBaseUrl, URI clientBaseUrl, URI transactionBaseUrl, URI auditBaseUrl,
		Duration connectTimeout, Duration readTimeout) {
}
