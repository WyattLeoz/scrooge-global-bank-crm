package com.scrooge.crm.accountmanagement.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("crm.account.audit")
public record AuditDeliveryProperties(int maxAttempts, Duration retryBackoff, Duration maxBackoff) {
	public AuditDeliveryProperties {
		if (maxAttempts != 3)
			throw new IllegalArgumentException("crm.account.audit.max-attempts must be the approved value 3");
		if (retryBackoff == null || retryBackoff.isZero() || retryBackoff.isNegative())
			throw new IllegalArgumentException("crm.account.audit.retry-backoff must be positive");
		if (maxBackoff == null || maxBackoff.compareTo(retryBackoff) < 0)
			throw new IllegalArgumentException("crm.account.audit.max-backoff must not be below retry-backoff");
	}

	public Duration delayAfter(int completedAttempts) {
		long multiplier = 1L << Math.min(completedAttempts - 1, 20);
		Duration candidate = retryBackoff.multipliedBy(multiplier);
		return candidate.compareTo(maxBackoff) > 0 ? maxBackoff : candidate;
	}
}
