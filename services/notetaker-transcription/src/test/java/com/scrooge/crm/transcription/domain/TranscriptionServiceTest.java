package com.scrooge.crm.transcription.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.transcription.Wavs;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Segment;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Word;
import com.scrooge.crm.transcription.domain.TranscriptionService.Transcription;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TranscriptionServiceTest {

    final SpeechToTextPort speech = mock(SpeechToTextPort.class);
    final TranscriptionService service = new TranscriptionService(speech, "en-US", Map.of("en", "en-US", "ZH", "zh-CN"));

    @Test
    void joinsTheSegmentsAndSaysHowLongTheAudioWas() {
        when(speech.recognize(any(), eq("en-US"))).thenReturn(List.of(
            new Segment(0.2, 1.4, "Morning, Mr Lim.", List.of(new Word("Morning,", 0.2, 0.6, 0.98), new Word("Mr", 0.7, 0.9, 0.99),
                new Word("Lim.", 0.9, 1.4, 0.97))),
            new Segment(1.8, 2.4, " Good to see you. ", List.of())));

        Transcription result = service.transcribe(Wavs.mono16(16_000, 3), "en");

        assertThat(result.text()).isEqualTo("Morning, Mr Lim. Good to see you.");
        assertThat(result.language()).isEqualTo("en");
        assertThat(result.duration()).isEqualTo(3.0);
        assertThat(result.segments()).hasSize(2);
    }

    @Test
    void silenceIsNoWords() {
        when(speech.recognize(any(), any())).thenReturn(List.of());

        Transcription result = service.transcribe(Wavs.mono16(16_000, 1), null);

        assertThat(result.text()).isEmpty();
        assertThat(result.segments()).isEmpty();
    }

    @Test
    void namesTheLanguageTheWayTranscribeDoes() {
        assertThat(service.languageCode(null)).isEqualTo("en-US");
        assertThat(service.languageCode(" ")).isEqualTo("en-US");
        assertThat(service.languageCode("en")).isEqualTo("en-US");
        assertThat(service.languageCode("zh")).isEqualTo("zh-CN");
        assertThat(service.languageCode("zh-cn")).isEqualTo("zh-CN");
        assertThat(service.languageCode("EN-us")).isEqualTo("en-US");
    }

    @Test
    void refusesALanguageNotOfferedBeforeSendingAnything() {
        assertThatThrownBy(() -> service.transcribe(Wavs.mono16(16_000, 1), "fr"))
            .isInstanceOf(TranscriptionException.BadAudio.class).hasMessageContaining("'fr' is not offered");
        verifyNoInteractions(speech);
    }

    @Test
    void refusesBadAudioBeforeSendingAnything() {
        assertThatThrownBy(() -> service.transcribe(new byte[] {1, 2, 3}, "en")).isInstanceOf(TranscriptionException.BadAudio.class);
        verifyNoInteractions(speech);
    }
}
