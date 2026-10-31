package com.scrooge.crm.clientrequest.infrastructure.transcription;

import com.scrooge.crm.clientrequest.domain.memory.SpeechToTextPort;
import com.scrooge.crm.clientrequest.infrastructure.config.TranscriptionProperties;
import java.time.Clock;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;

/**
 * Amazon Transcribe streaming over WebSocket. The browser opens the signed address itself and streams the microphone
 * straight to Transcribe, so audio never passes through this service and nothing is stored. Credentials come from the
 * default AWS chain (the ECS task role when deployed). With {@code provider: off} it is present but disabled.
 */
@Component
class TranscribeStreamingAdapter implements SpeechToTextPort {

    static final int SAMPLE_RATE = 16_000;

    private final TranscriptionProperties properties;
    private final AwsCredentialsProvider credentials;
    private final Clock clock;

    TranscribeStreamingAdapter(TranscriptionProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        this.credentials = properties.usesTranscribe() ? DefaultCredentialsProvider.builder().build() : null;
    }

    @Override
    public boolean isEnabled() {
        return credentials != null;
    }

    @Override
    public LiveSession open() {
        if (credentials == null) {
            throw new IllegalStateException("Transcription is switched off");
        }
        return TranscribePresigner.presign(credentials.resolveCredentials(), properties.region(), properties.languageCode(),
            SAMPLE_RATE, clock.instant());
    }
}
