package com.scrooge.crm.clientrequest.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.client-request.meetings.*}. {@code provider} is {@code fireflies} (Fireflies and Google Calendar, each
 * agent with their own access) or {@code seed} (bundled synthetic meetings, no network, for local runs and demos).
 */
@ConfigurationProperties("crm.client-request.meetings")
public record MeetingsProperties(String provider, String firefliesApiBaseUrl, String calendarApiBaseUrl) {

    public MeetingsProperties {
        provider = blank(provider) ? "fireflies" : provider.strip().toLowerCase(java.util.Locale.ROOT);
        if (!provider.equals("fireflies") && !provider.equals("seed")) {
            throw new IllegalStateException("crm.client-request.meetings.provider must be fireflies or seed");
        }
        firefliesApiBaseUrl = trimSlash(blank(firefliesApiBaseUrl) ? "https://api.fireflies.ai" : firefliesApiBaseUrl);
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
