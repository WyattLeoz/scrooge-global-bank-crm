package com.scrooge.crm.transcription.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.transcription.domain.SpeechToTextPort.Segment;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Word;
import com.scrooge.crm.transcription.domain.TranscriptionException;
import com.scrooge.crm.transcription.domain.TranscriptionService;
import com.scrooge.crm.transcription.domain.TranscriptionService.Transcription;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

@WebMvcTest(TranscriptionController.class)
@TestPropertySource(properties = "notetaker-transcription.token=bot-token")
class TranscriptionControllerTest {

    static final String URI = "/v1/audio/transcriptions";
    static final MockMultipartFile WAV = new MockMultipartFile("file", "audio.wav", "audio/wav", new byte[] {1, 2, 3, 4});
    static final Transcription RESULT = new Transcription("en", 1.5, "Good morning.", List.of(
        new Segment(0.1, 1.2, "Good morning.", List.of(new Word("Good", 0.1, 0.4, 0.99), new Word("morning.", 0.4, 1.2, 0.97)))));

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    TranscriptionService transcription;

    MvcTestResult post(String token, String... params) {
        var request = mvc.post().uri(URI).multipart().file(WAV).param("model", "whisper-1").param("timestamp_granularities", "word");
        for (int i = 0; i < params.length; i += 2) {
            request = request.param(params[i], params[i + 1]);
        }
        if (token != null) {
            request = request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
        }
        return request.exchange();
    }

    @Test
    void onlyTheBotMaySendAudio() {
        assertThat(post(null)).hasStatus(HttpStatus.UNAUTHORIZED).bodyJson().extractingPath("$.error.type").isEqualTo("invalid_request_error");
        assertThat(post("not-the-token")).hasStatus(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(transcription);
    }

    @Test
    void healthNeedsNoToken() {
        assertThat(mvc.get().uri("/actuator/health/liveness").exchange().getResponse().getStatus()).isNotEqualTo(401);
    }

    @Test
    void answersVerboseJsonTheWayTheBotReadsIt() {
        when(transcription.transcribe(any(), eq("en"))).thenReturn(RESULT);

        MvcTestResult result = post("bot-token", "response_format", "verbose_json", "language", "en", "prompt", "earlier words");

        assertThat(result).hasStatusOk().bodyJson().isLenientlyEqualTo("""
            {"task":"transcribe","language":"en","duration":1.5,"text":"Good morning.",
             "segments":[{"id":0,"start":0.1,"end":1.2,"text":"Good morning.",
               "words":[{"word":"Good","start":0.1,"end":0.4,"probability":0.99},{"word":"morning.","start":0.4,"end":1.2,"probability":0.97}]}]}
            """);
    }

    @Test
    void answersPlainJsonAndText() {
        when(transcription.transcribe(any(), any())).thenReturn(RESULT);

        assertThat(post("bot-token")).hasStatusOk().bodyJson().isStrictlyEqualTo("{\"text\":\"Good morning.\"}");
        assertThat(post("bot-token", "response_format", "text")).hasStatusOk().hasBodyTextEqualTo("Good morning.");
    }

    @Test
    void refusesAFormatItDoesNotOfferNamingIt() {
        assertThat(post("bot-token", "response_format", "srt")).hasStatus(HttpStatus.BAD_REQUEST)
            .bodyJson().extractingPath("$.error.message").asString().contains("'srt'");
        verifyNoInteractions(transcription);
    }

    @Test
    void needsTheFile() {
        assertThat(mvc.post().uri(URI).multipart().param("model", "whisper-1").header(HttpHeaders.AUTHORIZATION, "Bearer bot-token"))
            .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(mvc.post().uri(URI).contentType(MediaType.APPLICATION_JSON).content("{}").header(HttpHeaders.AUTHORIZATION, "Bearer bot-token"))
            .hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    @Test
    void saysWhenTryingAgainCanHelp() {
        when(transcription.transcribe(any(), any()))
            .thenThrow(new TranscriptionException.BadAudio("Send mono 16-bit PCM audio"))
            .thenThrow(new TranscriptionException.Busy(null))
            .thenThrow(new TranscriptionException.Unavailable("Speech to text is unavailable", null));

        assertThat(post("bot-token")).hasStatus(HttpStatus.BAD_REQUEST).bodyJson().extractingPath("$.error.message")
            .isEqualTo("Send mono 16-bit PCM audio");
        assertThat(post("bot-token")).hasStatus(HttpStatus.TOO_MANY_REQUESTS).bodyJson().extractingPath("$.error.type")
            .isEqualTo("rate_limit_error");
        assertThat(post("bot-token")).hasStatus(HttpStatus.SERVICE_UNAVAILABLE).bodyJson().extractingPath("$.error.type")
            .isEqualTo("server_error");
    }
}
