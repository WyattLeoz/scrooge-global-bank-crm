package com.scrooge.crm.transcription.domain;

/** Why a window of audio was not turned into words. Never carries audio or words. */
public abstract sealed class TranscriptionException extends RuntimeException {

    private TranscriptionException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The request itself is wrong; sending it again will not help. */
    public static final class BadAudio extends TranscriptionException {

        public BadAudio(String message) {
            super(message, null);
        }
    }

    /** Transcribe refused more streams for now; the bot backs off and tries again. */
    public static final class Busy extends TranscriptionException {

        public Busy(Throwable cause) {
            super("Speech to text is busy; try again shortly", cause);
        }
    }

    /** Transcribe failed, timed out or could not be reached; the bot tries again. */
    public static final class Unavailable extends TranscriptionException {

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
