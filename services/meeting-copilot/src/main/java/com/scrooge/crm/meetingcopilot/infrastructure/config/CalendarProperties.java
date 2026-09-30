package com.scrooge.crm.meetingcopilot.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed binding for {@code crm.copilot.calendar.*} - credentials for the
 * live Google Calendar connector (Phase 9 decided scope). Constructor-bound,
 * per AGENTS.md; never {@code @Value} on a field.
 *
 * <p>{@code refreshToken} is never logged - see AGENTS.md's logging rules.
 * The refresh-token grant is used so the service needs no interactive
 * consent at runtime.
 */
@ConfigurationProperties("crm.copilot.calendar")
public record CalendarProperties(boolean enabled, String clientId, String clientSecret, String refreshToken, String calendarId) {
}
