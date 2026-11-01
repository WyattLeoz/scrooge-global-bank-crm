package com.scrooge.crm.clientrequest.domain.notetaker;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.memory.TranscriptText;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerPort.Line;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class NotetakerTranscriptsTest {

    static final List<Line> CALL = List.of(
        new Line("Amelia Tan", 3725.5, 3729.25, "My son starts NS in January,\n so the  card limit matters."),
        new Line("Wei Ming <Lim>", 1.0, 3.5, "Thanks for making time."),
        new Line(null, 4.0, 5.0, "Sorry, who is that?"),
        new Line("Amelia Tan", 6.0, 6.5, "   "));

    @Test
    void cuesAreEarliestFirstWithTheSpeakersNameFromTheCall() {
        String vtt = NotetakerTranscripts.webVtt(CALL);

        assertThat(vtt).isEqualTo("""
            WEBVTT

            00:00:01.000 --> 00:00:03.500
            <v Wei Ming Lim>Thanks for making time.

            00:00:04.000 --> 00:00:05.000
            <v Unknown speaker>Sorry, who is that?

            01:02:05.500 --> 01:02:09.250
            <v Amelia Tan>My son starts NS in January, so the card limit matters.
            """);
    }

    @Test
    void clientMemoryReadsTheSameSpeakersBack() {
        TranscriptText.Parsed parsed = TranscriptText.transcript(NotetakerTranscripts.webVtt(CALL));

        assertThat(parsed.speakers()).containsExactlyElementsOf(NotetakerTranscripts.speakers(CALL));
        assertThat(NotetakerTranscripts.speakers(CALL)).containsExactly("Wei Ming Lim", "Unknown speaker", "Amelia Tan");
    }

    @Test
    void onlyWholeCuesUpToWhatClientMemoryReads() {
        List<Line> long_ = new ArrayList<>();
        for (int i = 0; i < 3_000; i++) {
            long_.add(new Line("Amelia Tan", i, i + 1, "x".repeat(100)));
        }

        String vtt = NotetakerTranscripts.webVtt(long_);

        assertThat(vtt.length()).isLessThanOrEqualTo(TranscriptText.MAX_CHARS);
        assertThat(vtt).endsWith("x\n");
    }

    @Test
    void theAgentIsTheOtherOfTwoSpeakersWhenOneIsClearlyTheClient() {
        assertThat(NotetakerTranscripts.agentSpeaker(List.of("Wei Ming Lim", "Amelia"), "Amelia Tan")).isEqualTo("Wei Ming Lim");
        assertThat(NotetakerTranscripts.agentSpeaker(List.of("amelia.tan", "Wei Ming"), "Amelia Tan")).isEqualTo("Wei Ming");

        assertThat(NotetakerTranscripts.agentSpeaker(List.of("Amelia Tan", "Amelia Lee"), "Amelia")).isNull();
        assertThat(NotetakerTranscripts.agentSpeaker(List.of("Wei Ming", "Kenji"), "Amelia Tan")).isNull();
        assertThat(NotetakerTranscripts.agentSpeaker(List.of("Wei Ming", "Amelia", "Kenji"), "Amelia Tan")).isNull();
        assertThat(NotetakerTranscripts.agentSpeaker(List.of("Wei Ming", "Amelia"), null)).isNull();
    }
}
