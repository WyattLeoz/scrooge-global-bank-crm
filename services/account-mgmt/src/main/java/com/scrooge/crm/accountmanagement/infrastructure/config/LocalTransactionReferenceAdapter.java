package com.scrooge.crm.accountmanagement.infrastructure.config;

import com.scrooge.crm.accountmanagement.domain.TransactionReferencePort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Transaction Management is outside this repository; the local lab models zero
 * references.
 */
@Configuration(proxyBeanMethods = false)
@Profile("local-test")
public class LocalTransactionReferenceAdapter {
	@Bean
	TransactionReferencePort localTransactionReferences() {
		return (accountId, token, correlationId) -> false;
	}
}
