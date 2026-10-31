package com.scrooge.crm.clientrequest.infrastructure.config;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code crm.client-request.transcription.*}: speech to text for client memory. {@code provider} is {@code off} (the
 * default: no Speak button) or {@code transcribe} (Amazon Transcribe streaming, in {@code region}, with the task role).
 * {@code languageCode} is a Transcribe streaming language; there is no Singapore English, so British English is the default.
 */
@ConfigurationProperties("crm.client-request.transcription")
public record TranscriptionProperties(String provider, String languageCode, String region) {

    public TranscriptionProperties {
        provider = blank(provider) ? "off" : provider.strip().toLowerCase(Locale.ROOT);
        if (!provider.equals("off") && !provider.equals("transcribe")) {
            throw new IllegalStateException("crm.client-request.transcription.provider must be off or transcribe");
        }
        languageCode = blank(languageCode) ? "en-GB" : languageCode.strip();
        region = blank(region) ? null : region.strip();
        if (provider.equals("transcribe") && region == null) {
            throw new IllegalStateException("crm.client-request.transcription.region is needed for transcribe");
        }
    }

    public boolean usesTranscribe() {
        return provider.equals("transcribe");
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
