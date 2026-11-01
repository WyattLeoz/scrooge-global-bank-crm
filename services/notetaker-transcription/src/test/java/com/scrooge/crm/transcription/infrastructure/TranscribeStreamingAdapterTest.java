package com.scrooge.crm.transcription.infrastructure;

import static com.scrooge.crm.transcription.infrastructure.TranscribeResultsTest.punctuation;
import static com.scrooge.crm.transcription.infrastructure.TranscribeResultsTest.result;
import static com.scrooge.crm.transcription.infrastructure.TranscribeResultsTest.word;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.transcription.Wavs;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Segment;
import com.scrooge.crm.transcription.domain.TranscriptionException;
import com.scrooge.crm.transcription.domain.WavAudio;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import software.amazon.awssdk.core.async.SdkPublisher;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.transcribestreaming.TranscribeStreamingAsyncClient;
import software.amazon.awssdk.services.transcribestreaming.model.AudioEvent;
import software.amazon.awssdk.services.transcribestreaming.model.AudioStream;
import software.amazon.awssdk.services.transcribestreaming.model.BadRequestException;
import software.amazon.awssdk.services.transcribestreaming.model.LanguageCode;
import software.amazon.awssdk.services.transcribestreaming.model.LimitExceededException;
import software.amazon.awssdk.services.transcribestreaming.model.MediaEncoding;
import software.amazon.awssdk.services.transcribestreaming.model.StartStreamTranscriptionRequest;
import software.amazon.awssdk.services.transcribestreaming.model.StartStreamTranscriptionResponse;
import software.amazon.awssdk.services.transcribestreaming.model.StartStreamTranscriptionResponseHandler;
import software.amazon.awssdk.services.transcribestreaming.model.Transcript;
import software.amazon.awssdk.services.transcribestreaming.model.TranscriptResultStream;

class TranscribeStreamingAdapterTest {

    final TranscribeStreamingAsyncClient transcribe = mock(TranscribeStreamingAsyncClient.class);
    final TranscribeStreamingAdapter adapter = new TranscribeStreamingAdapter(transcribe, Duration.ofMillis(200));
    final WavAudio audio = WavAudio.parse(Wavs.mono16(16_000, 0.25));

    /** Everything the publisher sends, read at once. */
    static List<byte[]> drain(Publisher<AudioStream> publisher) {
        List<byte[]> chunks = new ArrayList<>();
        publisher.subscribe(new Subscriber<>() {
            @Override
            public void onSubscribe(Subscription s) {
                s.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(AudioStream event) {
                chunks.add(((AudioEvent) event).audioChunk().asByteArray());
            }

            @Override
            public void onError(Throwable t) {
            }

            @Override
            public void onComplete() {
            }
        });
        return chunks;
    }

    static <T> Publisher<T> just(List<T> items) {
        return subscriber -> subscriber.onSubscribe(new Subscription() {
            int next;
            boolean done;

            @Override
            public void request(long n) {
                for (long i = 0; i < n && next < items.size(); i++) {
                    subscriber.onNext(items.get(next++));
                }
                if (next == items.size() && !done) {
                    done = true;
                    subscriber.onComplete();
                }
            }

            @Override
            public void cancel() {
                done = true;
            }
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void streamsTheAudioToTranscribeAndKeepsOnlyFinalResults() {
        List<byte[]> sent = new ArrayList<>();
        ArgumentCaptor<StartStreamTranscriptionRequest> request = ArgumentCaptor.forClass(StartStreamTranscriptionRequest.class);
        when(transcribe.startStreamTranscription(request.capture(), any(Publisher.class), any(StartStreamTranscriptionResponseHandler.class)))
            .thenAnswer(call -> {
                sent.addAll(drain(call.getArgument(1)));
                StartStreamTranscriptionResponseHandler handler = call.getArgument(2);
                handler.responseReceived(StartStreamTranscriptionResponse.builder().build());
                handler.onEventStream(SdkPublisher.adapt(just(List.<TranscriptResultStream>of(
                    TranscriptResultStream.transcriptEventBuilder().transcript(Transcript.builder().results(
                        result(true, 0, 0.2, "Morn", word("Morn", 0, 0.2, 0.4))).build()).build(),
                    TranscriptResultStream.transcriptEventBuilder().transcript(Transcript.builder().results(
                        result(false, 0, 0.25, "Morning.", word("Morning", 0, 0.25, 0.95), punctuation("."))).build()).build()))));
                handler.complete();
                return CompletableFuture.completedFuture(null);
            });

        List<Segment> segments = adapter.recognize(audio, "en-US");

        assertThat(segments).extracting(Segment::text).containsExactly("Morning.");
        assertThat(request.getValue().languageCode()).isEqualTo(LanguageCode.EN_US);
        assertThat(request.getValue().mediaEncoding()).isEqualTo(MediaEncoding.PCM);
        assertThat(request.getValue().mediaSampleRateHertz()).isEqualTo(16_000);
        assertThat(sent).extracting(chunk -> chunk.length).containsExactly(3_200, 3_200, 1_600);
    }

    @Test
    @SuppressWarnings("unchecked")
    void givesUpAfterTheTimeoutAndStopsTheStream() {
        CompletableFuture<Void> never = new CompletableFuture<>();
        when(transcribe.startStreamTranscription(any(StartStreamTranscriptionRequest.class), any(Publisher.class),
            any(StartStreamTranscriptionResponseHandler.class))).thenReturn(never);

        assertThatThrownBy(() -> adapter.recognize(audio, "en-US"))
            .isInstanceOf(TranscriptionException.Unavailable.class).hasMessageContaining("too long");
        assertThat(never).isCancelled();
    }

    @Test
    @SuppressWarnings("unchecked")
    void saysWhetherTryingAgainCanHelp() {
        when(transcribe.startStreamTranscription(any(StartStreamTranscriptionRequest.class), any(Publisher.class),
            any(StartStreamTranscriptionResponseHandler.class)))
            .thenReturn(CompletableFuture.failedFuture(LimitExceededException.builder().message("slow down").build()))
            .thenReturn(CompletableFuture.failedFuture(BadRequestException.builder().message("bad").build()))
            .thenReturn(CompletableFuture.failedFuture(SdkClientException.create("no route")));

        assertThatThrownBy(() -> adapter.recognize(audio, "en-US")).isInstanceOf(TranscriptionException.Busy.class);
        assertThatThrownBy(() -> adapter.recognize(audio, "en-US")).isInstanceOf(TranscriptionException.BadAudio.class);
        assertThatThrownBy(() -> adapter.recognize(audio, "en-US")).isInstanceOf(TranscriptionException.Unavailable.class);
    }
}
