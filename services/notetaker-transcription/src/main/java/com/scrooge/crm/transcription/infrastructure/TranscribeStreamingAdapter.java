package com.scrooge.crm.transcription.infrastructure;

import com.scrooge.crm.transcription.domain.SpeechToTextPort;
import com.scrooge.crm.transcription.domain.TranscriptionException;
import com.scrooge.crm.transcription.domain.WavAudio;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.transcribestreaming.TranscribeStreamingAsyncClient;
import software.amazon.awssdk.services.transcribestreaming.model.BadRequestException;
import software.amazon.awssdk.services.transcribestreaming.model.LimitExceededException;
import software.amazon.awssdk.services.transcribestreaming.model.MediaEncoding;
import software.amazon.awssdk.services.transcribestreaming.model.Result;
import software.amazon.awssdk.services.transcribestreaming.model.StartStreamTranscriptionRequest;
import software.amazon.awssdk.services.transcribestreaming.model.StartStreamTranscriptionResponseHandler;
import software.amazon.awssdk.services.transcribestreaming.model.TranscriptEvent;

/**
 * One Amazon Transcribe streaming session per window of audio, in Singapore. Only final results are kept, in memory, for
 * the answer. Logs say how long and how it ended, never what was said.
 */
class TranscribeStreamingAdapter implements SpeechToTextPort {

    private static final Logger log = LoggerFactory.getLogger(TranscribeStreamingAdapter.class);

    private final TranscribeStreamingAsyncClient transcribe;
    private final Duration timeout;

    TranscribeStreamingAdapter(TranscribeStreamingAsyncClient transcribe, Duration timeout) {
        this.transcribe = transcribe;
        this.timeout = timeout;
    }

    @Override
    public List<Segment> recognize(WavAudio audio, String languageCode) {
        List<Result> finals = Collections.synchronizedList(new ArrayList<>());
        StartStreamTranscriptionRequest request = StartStreamTranscriptionRequest.builder()
            .languageCode(languageCode)
            .mediaEncoding(MediaEncoding.PCM)
            .mediaSampleRateHertz(audio.sampleRate())
            .build();
        StartStreamTranscriptionResponseHandler handler = StartStreamTranscriptionResponseHandler.builder()
            .subscriber(event -> {
                if (event instanceof TranscriptEvent transcript && transcript.transcript() != null
                        && transcript.transcript().hasResults()) {
                    transcript.transcript().results().stream().filter(r -> !Boolean.TRUE.equals(r.isPartial())).forEach(finals::add);
                }
            })
            .build();
        long started = System.nanoTime();
        CompletableFuture<Void> call = transcribe.startStreamTranscription(request,
            new AudioChunks(audio.pcm(), AudioChunks.hundredMillis(audio.sampleRate())), handler);
        try {
            call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            call.cancel(true);
            log.warn("Transcribe took over {} ms for {} s of audio", timeout.toMillis(), Math.round(audio.seconds()));
            throw new TranscriptionException.Unavailable("Speech to text took too long", e);
        } catch (ExecutionException | CompletionException e) {
            throw failed(e.getCause() == null ? e : e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            call.cancel(true);
            throw new TranscriptionException.Unavailable("Stopped while transcribing", e);
        }
        List<Segment> segments;
        synchronized (finals) {
            segments = TranscribeResults.segments(List.copyOf(finals));
        }
        // The notetaker dashboard sums the last field into minutes transcribed, so it stays last. Says how much, never what.
        log.info("Transcribed in {} ms, audio_seconds {}", (System.nanoTime() - started) / 1_000_000,
            String.format(Locale.ROOT, "%.1f", audio.seconds()));
        return segments;
    }

    private static TranscriptionException failed(Throwable cause) {
        log.warn("Transcribe failed: {}", cause.getClass().getSimpleName());
        if (cause instanceof LimitExceededException) {
            return new TranscriptionException.Busy(cause);
        }
        if (cause instanceof BadRequestException) {
            return new TranscriptionException.BadAudio("Speech to text refused this audio");
        }
        return new TranscriptionException.Unavailable("Speech to text is unavailable", cause);
    }
}
