package com.scrooge.crm.meetingcopilot.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Typed binding for {@code crm.copilot.google-docs.*} - credentials for the
 * Google Docs export. Constructor-bound, per AGENTS.md; never {@code @Value}
 * on a field.
 *
 * <p>The refresh token must carry the {@code drive.file} scope, which only
 * lets this app touch files it created itself. {@code refreshToken} is never
 * logged - see AGENTS.md's logging rules. The refresh-token grant is used so
 * the service needs no interactive consent at runtime, mirroring
 * {@link GmailProperties} and {@link CalendarProperties}.
 */
@ConfigurationProperties("crm.copilot.google-docs")
public record GoogleDocsProperties(boolean enabled, String clientId, String clientSecret, String refreshToken) {
}
