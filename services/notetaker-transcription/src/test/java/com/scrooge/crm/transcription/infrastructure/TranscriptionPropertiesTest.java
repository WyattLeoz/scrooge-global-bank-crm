package com.scrooge.crm.transcription.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TranscriptionPropertiesTest {

    @Test
    void runsOnlyInSingapore() {
        assertThatThrownBy(() -> new TranscriptionProperties("t", "us-east-1", "en-US", Map.of(), null))
            .hasMessageContaining("must be ap-southeast-1");
        assertThatThrownBy(() -> new TranscriptionProperties("t", null, "en-US", Map.of(), null))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void needsTheBotsToken() {
        assertThatThrownBy(() -> new TranscriptionProperties(" ", "ap-southeast-1", "en-US", Map.of(), null))
            .hasMessageContaining("TRANSCRIPTION_TOKEN");
    }

    @Test
    void waitsTwentyFiveSecondsUnlessToldOtherwise() {
        TranscriptionProperties properties = new TranscriptionProperties("t", "ap-southeast-1", "en-US", null, null);

        assertThat(properties.timeout()).isEqualTo(Duration.ofSeconds(25));
        assertThat(properties.languages()).isEmpty();
    }
}
