package com.scrooge.crm.transcription.infrastructure;

import java.time.Duration;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param token the bearer token the meeting bot sends; required
 * @param region where Transcribe runs; only Singapore, so client audio never leaves it
 * @param defaultLanguage the Transcribe language code when the bot names none
 * @param languages Transcribe language codes by the two-letter code the bot may send
 * @param timeout how long one window may take; under the bot's own 30 seconds
 */
@ConfigurationProperties("notetaker-transcription")
public record TranscriptionProperties(String token, String region, String defaultLanguage, Map<String, String> languages,
                                      Duration timeout) {

    public static final String SINGAPORE = "ap-southeast-1";

    public TranscriptionProperties {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Set notetaker-transcription.token (TRANSCRIPTION_TOKEN) to the token the bot sends");
        }
        if (!SINGAPORE.equals(region)) {
            throw new IllegalArgumentException("notetaker-transcription.region must be " + SINGAPORE + ": client audio stays in Singapore");
        }
        languages = languages == null ? Map.of() : Map.copyOf(languages);
        timeout = timeout == null ? Duration.ofSeconds(25) : timeout;
    }
}
