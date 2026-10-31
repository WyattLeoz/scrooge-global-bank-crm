package com.scrooge.crm.clientrequest.domain.memory;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.meetings.TranscriptPort.Sentence;
import org.junit.jupiter.api.Test;

class TranscriptTextTest {

    @Test
    void readsWebVttVoicesFromTeamsAndJoinsAShortRunOfOneSpeaker() {
        TranscriptText.Parsed parsed = TranscriptText.transcript("""
            WEBVTT

            1
            00:00:03.120 --> 00:00:05.000
            <v Maya Lim>Hi Mrs Tan, thanks for coming in.</v>

            2
            00:00:05.500 --> 00:00:07.000
            <v Maya Lim>How have you been?</v>

            00:01:02.000 --> 00:01:09.000
            <v.loud Amelia Tan>My daughter Rachel is getting married in March!</v>
            """);

        assertThat(parsed.speakers()).containsExactly("Maya Lim", "Amelia Tan");
        assertThat(parsed.sentences()).containsExactly(
            new Sentence("Maya Lim", "Hi Mrs Tan, thanks for coming in. How have you been?", 3),
            new Sentence("Amelia Tan", "My daughter Rachel is getting married in March!", 62));
    }

    @Test
    void readsSrtAndZoomStyleNameColonCues() {
        TranscriptText.Parsed parsed = TranscriptText.transcript("""
            1
            00:00:01,000 --> 00:00:04,000
            Maya Lim: I'll send you the new rates by Friday.

            2
            01:00:04,500 --> 01:00:06,000
            Amelia Tan: Thank you.
            """);

        assertThat(parsed.sentences()).containsExactly(
            new Sentence("Maya Lim", "I'll send you the new rates by Friday.", 1),
            new Sentence("Amelia Tan", "Thank you.", 3604));
    }

    @Test
    void readsPlainTextWithNamesTimesAndContinuationLines() {
        TranscriptText.Parsed parsed = TranscriptText.transcript("""
            [00:12] Maya Lim: Morning!
            Amelia Tan (01:05): My FD matures in December.
            And I want to plan for it.
            Maya Lim - 02:10
            Let me check the rates.
            03:00 Amelia Tan
            Sure.
            """);

        assertThat(parsed.speakers()).containsExactly("Maya Lim", "Amelia Tan");
        assertThat(parsed.sentences()).containsExactly(
            new Sentence("Maya Lim", "Morning!", 12),
            new Sentence("Amelia Tan", "My FD matures in December. And I want to plan for it.", 65),
            new Sentence("Maya Lim", "Let me check the rates.", 130),
            new Sentence("Amelia Tan", "Sure.", 180));
    }

    @Test
    void textWithNoNamesIsReadAsTheAgentsOwnNotes() {
        TranscriptText.Parsed parsed = TranscriptText.transcript("Met Mrs Tan today.\n\nHer son starts NS in January.");

        assertThat(parsed.hasSpeakers()).isFalse();
        assertThat(parsed.sentences()).containsExactly(
            new Sentence(TranscriptText.AGENT, "Met Mrs Tan today.", 0),
            new Sentence(TranscriptText.AGENT, "Her son starts NS in January.", 0));
    }

    @Test
    void headingsAndNumbersAreNotSpeakers() {
        assertThat(TranscriptText.isName("Amelia Tan")).isTrue();
        assertThat(TranscriptText.isName("Siti Nur'aini binte Ali")).isTrue();
        assertThat(TranscriptText.isName("Action items")).isFalse();
        assertThat(TranscriptText.isName("Note")).isFalse();
        assertThat(TranscriptText.isName("Room 4")).isFalse();
        assertThat(TranscriptText.isName("This is a long line that says a lot")).isFalse();
    }

    @Test
    void findsTheSpeakerIgnoringCaseAndSpacing() {
        TranscriptText.Parsed parsed = TranscriptText.transcript("Maya  Lim: Hello there\nAmelia Tan: Hi");

        assertThat(TranscriptText.speaker(parsed, " maya lim ")).isEqualTo("Maya Lim");
        assertThat(TranscriptText.speaker(parsed, "Someone Else")).isNull();
    }
}
