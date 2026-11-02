package com.scrooge.crm.clientrequest.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.client-request.meetings.*}. {@code provider} is {@code google} (each agent's own Google Calendar) or
 * {@code seed} (bundled synthetic meetings, no network, for local runs and demos).
 */
@ConfigurationProperties("crm.client-request.meetings")
public record MeetingsProperties(String provider, String calendarApiBaseUrl) {

    public MeetingsProperties {
        provider = blank(provider) ? "google" : provider.strip().toLowerCase(java.util.Locale.ROOT);
        if (!provider.equals("google") && !provider.equals("seed")) {
            throw new IllegalStateException("crm.client-request.meetings.provider must be google or seed");
        }
        calendarApiBaseUrl = trimSlash(blank(calendarApiBaseUrl) ? "https://www.googleapis.com" : calendarApiBaseUrl);
    }

    private static String trimSlash(String url) {
        String value = url.strip();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
