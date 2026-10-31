package com.scrooge.crm.clientrequest.domain.memory;

import java.time.Instant;

/** Live speech to text that the browser talks to directly, so no audio passes through or is kept by this service. */
public interface SpeechToTextPort {

    /** False when no speech service is configured; the Speak option is then not offered. */
    boolean isEnabled();

    /** A short-lived address for one live transcription the browser opens itself. */
    LiveSession open();

    /**
     * @param url where the browser streams audio and reads words back
     * @param sampleRate the rate the audio must be sent at, in hertz, as 16-bit mono PCM
     * @param expiresAt the address must be opened before this; an open stream carries on after it
     */
    record LiveSession(String url, String languageCode, int sampleRate, Instant expiresAt) {
    }
}
