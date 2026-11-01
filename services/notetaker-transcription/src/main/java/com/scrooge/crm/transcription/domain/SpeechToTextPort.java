package com.scrooge.crm.transcription.domain;

import java.util.List;

/** A speech service in AWS Singapore that turns one window of audio into final words, keeping nothing. */
public interface SpeechToTextPort {

    /**
     * @param languageCode a Transcribe language code, such as {@code en-US}
     * @return the final segments, earliest first; empty for silence
     */
    List<Segment> recognize(WavAudio audio, String languageCode);

    /** Seconds from the start of the window. */
    record Segment(double start, double end, String text, List<Word> words) {

        public Segment {
            words = List.copyOf(words);
        }
    }

    /** One spoken word with any punctuation after it; {@code probability} is the service's confidence, 0 to 1. */
    record Word(String word, double start, double end, double probability) {
    }
}
