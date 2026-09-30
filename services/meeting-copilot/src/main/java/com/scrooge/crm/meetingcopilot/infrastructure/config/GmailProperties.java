package com.scrooge.crm.meetingcopilot.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed binding for {@code crm.copilot.gmail.*} - credentials for the live
 * Gmail connector. Constructor-bound, per AGENTS.md; never {@code @Value}
 * on a field.
 *
 * <p>{@code refreshToken} is never logged - see AGENTS.md's logging rules.
 * The refresh-token grant is used so the service needs no interactive
 * consent at runtime, mirroring {@link CalendarProperties}.
 */
@ConfigurationProperties("crm.copilot.gmail")
public record GmailProperties(boolean enabled, String clientId, String clientSecret, String refreshToken) {
}
