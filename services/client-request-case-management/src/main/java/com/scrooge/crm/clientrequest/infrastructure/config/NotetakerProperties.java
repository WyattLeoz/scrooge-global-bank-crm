package com.scrooge.crm.clientrequest.infrastructure.config;

import java.time.Duration;
import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.client-request.notetaker.*}: the AI notetaker for client meetings. {@code provider} is {@code off} (the
 * default: no Send notetaker) or {@code vexa} (a self-hosted Vexa reached inside the VPC at {@code baseUrl} with the CRM's
 * own Vexa key; Vexa transcribes with Amazon Transcribe in Singapore through the notetaker transcription service).
 * {@code language} is the two-letter code the bot asks speech to text for.
 */
@ConfigurationProperties("crm.client-request.notetaker")
public record NotetakerProperties(String provider, String baseUrl, String apiKey, String botName, String language,
                                  Duration lobbyWait, Duration aloneWait, Duration sweepInterval) {

    public NotetakerProperties {
        provider = blank(provider) ? "off" : provider.strip().toLowerCase(Locale.ROOT);
        if (!provider.equals("off") && !provider.equals("vexa")) {
            throw new IllegalStateException("crm.client-request.notetaker.provider must be off or vexa");
        }
        baseUrl = blank(baseUrl) ? null : trimSlash(baseUrl);
        apiKey = blank(apiKey) ? null : apiKey.strip();
        if (provider.equals("vexa") && (baseUrl == null || apiKey == null)) {
            throw new IllegalStateException("crm.client-request.notetaker.base-url and api-key are needed for vexa");
        }
        botName = blank(botName) ? "Scrooge notetaker" : botName.strip();
        language = blank(language) ? "en" : language.strip();
        lobbyWait = lobbyWait == null ? Duration.ofMinutes(15) : lobbyWait;
        aloneWait = aloneWait == null ? Duration.ofMinutes(2) : aloneWait;
        sweepInterval = sweepInterval == null ? Duration.ofMinutes(10) : sweepInterval;
    }

    public boolean usesVexa() {
        return provider.equals("vexa");
    }

    private static String trimSlash(String url) {
        String value = url.strip();
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
