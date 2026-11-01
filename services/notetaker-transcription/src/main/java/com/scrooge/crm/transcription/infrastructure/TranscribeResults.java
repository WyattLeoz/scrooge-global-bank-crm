package com.scrooge.crm.transcription.infrastructure;

import com.scrooge.crm.transcription.domain.SpeechToTextPort.Segment;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Word;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import software.amazon.awssdk.services.transcribestreaming.model.Alternative;
import software.amazon.awssdk.services.transcribestreaming.model.Item;
import software.amazon.awssdk.services.transcribestreaming.model.ItemType;
import software.amazon.awssdk.services.transcribestreaming.model.Result;

/** Transcribe's final results as segments the Whisper way: one per result, punctuation kept on the word before it. Pure. */
final class TranscribeResults {

    private TranscribeResults() {
    }

    static List<Segment> segments(List<Result> results) {
        List<Segment> segments = new ArrayList<>();
        results.stream()
            .filter(r -> !Boolean.TRUE.equals(r.isPartial()) && r.hasAlternatives() && !r.alternatives().isEmpty())
            .sorted(Comparator.comparingDouble(r -> seconds(r.startTime())))
            .forEach(r -> {
                Alternative best = r.alternatives().getFirst();
                String text = best.transcript() == null ? "" : best.transcript().strip();
                if (!text.isEmpty()) {
                    segments.add(new Segment(seconds(r.startTime()), seconds(r.endTime()), text, words(best)));
                }
            });
        return segments;
    }

    private static List<Word> words(Alternative alternative) {
        List<Word> words = new ArrayList<>();
        if (!alternative.hasItems()) {
            return words;
        }
        for (Item item : alternative.items()) {
            if (item.content() == null || item.content().isBlank()) {
                continue;
            }
            if (item.type() == ItemType.PUNCTUATION) {
                if (!words.isEmpty()) {
                    Word last = words.removeLast();
                    words.add(new Word(last.word() + item.content(), last.start(), last.end(), last.probability()));
                }
                continue;
            }
            double confidence = item.confidence() == null ? 1.0 : item.confidence();
            words.add(new Word(item.content(), seconds(item.startTime()), seconds(item.endTime()), confidence));
        }
        return words;
    }

    private static double seconds(Double value) {
        return value == null ? 0.0 : value;
    }
}
