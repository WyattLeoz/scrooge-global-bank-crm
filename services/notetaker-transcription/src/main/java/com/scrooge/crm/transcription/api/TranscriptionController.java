package com.scrooge.crm.transcription.api;

import com.scrooge.crm.transcription.domain.SpeechToTextPort.Segment;
import com.scrooge.crm.transcription.domain.SpeechToTextPort.Word;
import com.scrooge.crm.transcription.domain.TranscriptionException;
import com.scrooge.crm.transcription.domain.TranscriptionService;
import com.scrooge.crm.transcription.domain.TranscriptionService.Transcription;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The transcription call the meeting bot makes for each window of a speaker's audio, in the OpenAI-compatible shape it
 * speaks: a multipart {@code file} (WAV) with {@code response_format} and an optional {@code language}. The bot's other
 * parts ({@code model}, {@code prompt}, {@code timestamp_granularities} and its voice-detection hints) are accepted and
 * not used: Transcribe picks its own model and always gives word times.
 */
@RestController
class TranscriptionController {

    private final TranscriptionService transcription;

    TranscriptionController(TranscriptionService transcription) {
        this.transcription = transcription;
    }

    @PostMapping(path = "/v1/audio/transcriptions", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<?> transcribe(@RequestPart("file") MultipartFile file,
                                 @RequestParam(name = "response_format", defaultValue = "json") String responseFormat,
                                 @RequestParam(name = "language", required = false) String language) throws IOException {
        if (!List.of("json", "verbose_json", "text").contains(responseFormat)) {
            throw new TranscriptionException.BadAudio("The response_format '" + responseFormat + "' is not offered: use json, verbose_json or text");
        }
        Transcription result = transcription.transcribe(file.getBytes(), language);
        return switch (responseFormat) {
            case "verbose_json" -> ResponseEntity.ok(Verbose.of(result));
            case "text" -> ResponseEntity.ok().contentType(MediaType.TEXT_PLAIN).body(result.text());
            default -> ResponseEntity.ok(Map.of("text", result.text()));
        };
    }

    /** Whisper's {@code verbose_json}, without the scores Transcribe has no equivalent for. */
    record Verbose(String task, String language, double duration, String text, List<VerboseSegment> segments) {

        static Verbose of(Transcription result) {
            List<Segment> segments = result.segments();
            return new Verbose("transcribe", result.language(), result.duration(), result.text(),
                IntStream.range(0, segments.size()).mapToObj(i -> VerboseSegment.of(i, segments.get(i))).toList());
        }
    }

    record VerboseSegment(int id, double start, double end, String text, List<Word> words) {

        static VerboseSegment of(int id, Segment segment) {
            return new VerboseSegment(id, segment.start(), segment.end(), segment.text(), segment.words());
        }
    }
}
