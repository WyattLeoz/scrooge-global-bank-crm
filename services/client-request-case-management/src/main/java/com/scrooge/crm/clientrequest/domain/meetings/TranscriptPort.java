package com.scrooge.crm.clientrequest.domain.meetings;

import java.time.Instant;
import java.util.List;

/**
 * A meeting recorder with the agent's own API key. A transcript is read to extract facts and is never stored.
 */
public interface TranscriptPort {

    /** False for the seed provider, which has no key to save. */
    default boolean needsKey() {
        return true;
    }

    /** @throws MeetingSourceException.Rejected if the key is not accepted */
    Account account(String key);

    /** Past meetings the client took part in, newest first. */
    List<TranscriptSummary> transcripts(String key, String clientEmail, Instant from, Instant to);

    Transcript transcript(String key, String transcriptId);

    record Account(String email, String name) {
    }

    record TranscriptSummary(String id, String title, Instant startedAt, Integer durationSeconds, String url,
                             String calendarEventId) {
    }

    /** @param startSeconds when the sentence starts in the recording */
    record Sentence(String speaker, String text, int startSeconds) {
    }

    record Transcript(TranscriptSummary summary, String organizerEmail, List<String> participants, List<Sentence> sentences) {

        public Transcript {
            participants = List.copyOf(participants);
            sentences = List.copyOf(sentences);
        }
    }
}
