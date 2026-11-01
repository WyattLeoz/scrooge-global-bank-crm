package com.scrooge.crm.transcription.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.transcription.Wavs;
import com.scrooge.crm.transcription.domain.SpeechToTextPort;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Segment;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Word;
import com.scrooge.crm.transcription.domain.WavAudio;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * The whole service over real HTTP, with the request the meeting bot builds byte for byte (its transcription client
 * writes the multipart body itself). Transcribe is replaced; everything in front of it is real.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"notetaker-transcription.token=it-bot-token"})
class TranscriptionIT {

    @LocalServerPort
    int port;

    @MockitoBean
    SpeechToTextPort speech;

    final HttpClient http = HttpClient.newHttpClient();

    /** As the bot's {@code TranscriptionClient.sendRequest} writes it. */
    static byte[] botRequest(String boundary, byte[] wav) {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio.wav\"\r\n"
            + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.writeBytes(wav);
        body.writeBytes("\r\n".getBytes(StandardCharsets.UTF_8));
        for (String[] part : new String[][] {{"model", "whisper-1"}, {"response_format", "verbose_json"}, {"language", "en"},
            {"timestamp_granularities", "word"}, {"prompt", "Thanks for coming in."}}) {
            body.writeBytes(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + part[0] + "\"\r\n\r\n" + part[1] + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
        }
        body.writeBytes(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return body.toByteArray();
    }

    HttpResponse<String> send(String token, byte[] body, String boundary) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/v1/audio/transcriptions"))
            .header("Content-Type", "multipart/form-data; boundary=" + boundary)
            .POST(HttpRequest.BodyPublishers.ofByteArray(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void answersTheBotsRequest() throws Exception {
        when(speech.recognize(any(), eq("en-GB"))).thenReturn(List.of(
            new Segment(0.3, 1.1, "See you Friday.", List.of(new Word("See", 0.3, 0.5, 0.99), new Word("you", 0.5, 0.7, 0.99),
                new Word("Friday.", 0.7, 1.1, 0.95)))));
        String boundary = "----FormBoundary" + Long.toString(System.nanoTime(), 36);

        HttpResponse<String> response = send("it-bot-token", botRequest(boundary, Wavs.mono16(16_000, 2)), boundary);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"text\":\"See you Friday.\"", "\"language\":\"en\"", "\"duration\":2.0",
            "\"word\":\"Friday.\"");
        ArgumentCaptor<WavAudio> audio = ArgumentCaptor.forClass(WavAudio.class);
        verify(speech).recognize(audio.capture(), eq("en-GB"));
        assertThat(audio.getValue().sampleRate()).isEqualTo(16_000);
        assertThat(audio.getValue().pcm()).hasSize(64_000);
    }

    @Test
    void refusesAnyoneWithoutTheToken() throws Exception {
        String boundary = "b";

        assertThat(send(null, botRequest(boundary, Wavs.mono16(16_000, 1)), boundary).statusCode()).isEqualTo(401);
        assertThat(send("guess", botRequest(boundary, Wavs.mono16(16_000, 1)), boundary).statusCode()).isEqualTo(401);
    }

    @Test
    void refusesMoreAudioThanAWindowWithoutAskingTranscribe() throws Exception {
        String boundary = "b";

        HttpResponse<String> tooLong = send("it-bot-token", botRequest(boundary, Wavs.mono16(8_000, 121)), boundary);

        assertThat(tooLong.statusCode()).isEqualTo(400);
        assertThat(tooLong.body()).contains("at most 120 seconds");
        verifyNoInteractions(speech);
        HttpResponse<String> health = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health")).build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(health.statusCode()).isEqualTo(200);
    }
}
