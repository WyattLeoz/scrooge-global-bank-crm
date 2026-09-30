package com.scrooge.crm.meetingcopilot.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed binding for {@code crm.copilot.ai.*} - which {@code ChatCompletionPort}
 * adapter is active and its credentials. Constructor-bound, per AGENTS.md;
 * never {@code @Value} on a field. {@code apiKey} is never logged.
 */
@ConfigurationProperties("crm.copilot.ai")
public record AiProperties(String provider, String apiKey, String model) {
}
