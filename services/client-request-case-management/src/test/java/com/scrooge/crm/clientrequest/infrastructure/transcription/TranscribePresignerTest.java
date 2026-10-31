package com.scrooge.crm.clientrequest.infrastructure.transcription;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.memory.SpeechToTextPort.LiveSession;
import java.net.URI;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;

class TranscribePresignerTest {

    private static final Instant NOW = Instant.parse("2026-10-31T09:30:00Z");

    @Test
    void signsTheStreamingAddressForTheRegionWithTheSessionToken() {
        LiveSession session = TranscribePresigner.presign(
            AwsSessionCredentials.create("ASIAEXAMPLE", "secret", "token/with+chars="), "ap-southeast-1", "en-GB", 16_000, NOW);

        URI uri = URI.create(session.url());
        assertThat(uri.getScheme()).isEqualTo("wss");
        assertThat(uri.getHost()).isEqualTo("transcribestreaming.ap-southeast-1.amazonaws.com");
        assertThat(uri.getPort()).isEqualTo(8443);
        assertThat(uri.getPath()).isEqualTo("/stream-transcription-websocket");
        assertThat(uri.getRawQuery()).startsWith("X-Amz-Algorithm=AWS4-HMAC-SHA256"
            + "&X-Amz-Credential=ASIAEXAMPLE%2F20261031%2Fap-southeast-1%2Ftranscribe%2Faws4_request"
            + "&X-Amz-Date=20261031T093000Z&X-Amz-Expires=300"
            + "&X-Amz-Security-Token=token%2Fwith%2Bchars%3D&X-Amz-SignedHeaders=host"
            + "&language-code=en-GB&media-encoding=pcm&sample-rate=16000&X-Amz-Signature=");
        assertThat(uri.getRawQuery()).matches(".*&X-Amz-Signature=[0-9a-f]{64}$");
        assertThat(session.expiresAt()).isEqualTo(NOW.plusSeconds(300));
        assertThat(session.sampleRate()).isEqualTo(16_000);
    }

    @Test
    void theSignatureDependsOnTheSecretAndTheTime() {
        String one = TranscribePresigner.presign(AwsBasicCredentials.create("AKIA", "secret-1"), "ap-southeast-1", "en-GB", 16_000, NOW).url();
        String same = TranscribePresigner.presign(AwsBasicCredentials.create("AKIA", "secret-1"), "ap-southeast-1", "en-GB", 16_000, NOW).url();
        String otherSecret = TranscribePresigner.presign(AwsBasicCredentials.create("AKIA", "secret-2"), "ap-southeast-1", "en-GB", 16_000, NOW).url();
        String later = TranscribePresigner.presign(AwsBasicCredentials.create("AKIA", "secret-1"), "ap-southeast-1", "en-GB", 16_000,
            NOW.plusSeconds(1)).url();

        assertThat(one).isEqualTo(same).doesNotContain("X-Amz-Security-Token");
        assertThat(signature(one)).isNotEqualTo(signature(otherSecret)).isNotEqualTo(signature(later));
    }

    @Test
    void encodesEverythingButUnreservedCharacters() {
        assertThat(TranscribePresigner.encode("a-Z_0.~ /+=:")).isEqualTo("a-Z_0.~%20%2F%2B%3D%3A");
    }

    private static String signature(String url) {
        return url.substring(url.indexOf("X-Amz-Signature=") + 16);
    }
}
