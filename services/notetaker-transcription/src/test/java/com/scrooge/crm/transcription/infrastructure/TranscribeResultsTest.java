package com.scrooge.crm.transcription.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.transcription.domain.SpeechToTextPort.Segment;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Word;
import java.util.List;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.transcribestreaming.model.Alternative;
import software.amazon.awssdk.services.transcribestreaming.model.Item;
import software.amazon.awssdk.services.transcribestreaming.model.ItemType;
import software.amazon.awssdk.services.transcribestreaming.model.Result;

class TranscribeResultsTest {

    static Item word(String content, double start, double end, Double confidence) {
        return Item.builder().type(ItemType.PRONUNCIATION).content(content).startTime(start).endTime(end).confidence(confidence).build();
    }

    static Item punctuation(String content) {
        return Item.builder().type(ItemType.PUNCTUATION).content(content).build();
    }

    static Result result(boolean partial, double start, double end, String transcript, Item... items) {
        return Result.builder().isPartial(partial).startTime(start).endTime(end)
            .alternatives(Alternative.builder().transcript(transcript).items(items).build()).build();
    }

    @Test
    void oneSegmentPerFinalResultWithPunctuationOnTheWordBefore() {
        List<Segment> segments = TranscribeResults.segments(List.of(
            result(false, 0.12, 1.5, "Hello, Mr Tan.", word("Hello", 0.12, 0.5, 0.98), punctuation(","), word("Mr", 0.6, 0.8, 0.97),
                word("Tan", 0.8, 1.5, null), punctuation("."))));

        assertThat(segments).containsExactly(new Segment(0.12, 1.5, "Hello, Mr Tan.", List.of(
            new Word("Hello,", 0.12, 0.5, 0.98), new Word("Mr", 0.6, 0.8, 0.97), new Word("Tan.", 0.8, 1.5, 1.0))));
    }

    @Test
    void leavesOutPartialAndEmptyResultsAndPutsTheRestInOrder() {
        List<Segment> segments = TranscribeResults.segments(List.of(
            result(false, 3.0, 4.0, "Second.", word("Second", 3.0, 4.0, 0.9), punctuation(".")),
            result(true, 0.0, 1.0, "Draft", word("Draft", 0.0, 1.0, 0.5)),
            result(false, 1.0, 2.0, "  "),
            Result.builder().isPartial(false).startTime(5.0).endTime(6.0).build(),
            result(false, 0.5, 1.0, "First.", word("First", 0.5, 1.0, 0.9), punctuation("."))));

        assertThat(segments).extracting(Segment::text).containsExactly("First.", "Second.");
    }

    @Test
    void punctuationWithNoWordBeforeItIsDropped() {
        List<Segment> segments = TranscribeResults.segments(List.of(result(false, 0, 1, "... yes", punctuation("..."),
            word("yes", 0.2, 0.5, 0.9))));

        assertThat(segments.getFirst().words()).containsExactly(new Word("yes", 0.2, 0.5, 0.9));
    }
}
