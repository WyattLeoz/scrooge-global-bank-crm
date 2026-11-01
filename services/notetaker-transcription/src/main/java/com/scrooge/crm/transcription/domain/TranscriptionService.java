package com.scrooge.crm.transcription.domain;

import com.scrooge.crm.transcription.domain.SpeechToTextPort.Segment;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * One window of a meeting speaker's audio in, its words out. The bot names a language the Whisper way ({@code en});
 * Transcribe needs a locale ({@code en-US}), so only the languages set here are offered. Nothing is kept or logged.
 */
public class TranscriptionService {

    private final SpeechToTextPort speech;
    private final String defaultLanguage;
    private final Map<String, String> languages;

    /**
     * @param defaultLanguage the Transcribe language code when the bot names none
     * @param languages Transcribe language codes by the two-letter code the bot sends
     */
    public TranscriptionService(SpeechToTextPort speech, String defaultLanguage, Map<String, String> languages) {
        this.speech = speech;
        this.defaultLanguage = defaultLanguage;
        this.languages = languages.entrySet().stream()
            .collect(Collectors.toUnmodifiableMap(e -> e.getKey().toLowerCase(Locale.ROOT), Map.Entry::getValue));
    }

    /** @param language the two-letter code of the language used, as the bot reads it back */
    public record Transcription(String language, double duration, String text, List<Segment> segments) {

        public Transcription {
            segments = List.copyOf(segments);
        }
    }

    /** @param language the two-letter code (or a Transcribe code offered here); the default when blank */
    public Transcription transcribe(byte[] wav, String language) {
        String code = languageCode(language);
        WavAudio audio = WavAudio.parse(wav);
        List<Segment> segments = speech.recognize(audio, code);
        String text = segments.stream().map(Segment::text).map(String::strip).filter(s -> !s.isEmpty())
            .collect(Collectors.joining(" "));
        return new Transcription(code.substring(0, 2).toLowerCase(Locale.ROOT), audio.seconds(), text, segments);
    }

    String languageCode(String language) {
        if (language == null || language.isBlank()) {
            return defaultLanguage;
        }
        String asked = language.strip();
        if (asked.equalsIgnoreCase(defaultLanguage)) {
            return defaultLanguage;
        }
        String mapped = languages.get(asked.toLowerCase(Locale.ROOT));
        if (mapped != null) {
            return mapped;
        }
        return languages.values().stream().filter(asked::equalsIgnoreCase).findFirst()
            .orElseThrow(() -> new TranscriptionException.BadAudio("The language '" + asked + "' is not offered here"));
    }
}
