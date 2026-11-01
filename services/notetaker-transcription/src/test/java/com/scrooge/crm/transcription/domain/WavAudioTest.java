package com.scrooge.crm.transcription.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.transcription.Wavs;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class WavAudioTest {

    @Test
    void readsTheBotsMonoSixteenBitWindow() {
        WavAudio audio = WavAudio.parse(Wavs.mono16(16_000, 2.5));

        assertThat(audio.sampleRate()).isEqualTo(16_000);
        assertThat(audio.pcm()).hasSize(80_000);
        assertThat(audio.seconds()).isEqualTo(2.5);
    }

    @Test
    void skipsChunksBeforeTheAudio() {
        byte[] plain = Wavs.mono16(16_000, 1);
        ByteArrayOutputStream withList = new ByteArrayOutputStream();
        withList.write(plain, 0, 36);
        // An odd-sized LIST chunk, padded to an even length as RIFF requires.
        withList.writeBytes("LIST".getBytes(StandardCharsets.US_ASCII));
        withList.writeBytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(3).array());
        withList.writeBytes(new byte[] {1, 2, 3, 0});
        withList.write(plain, 36, plain.length - 36);

        assertThat(WavAudio.parse(withList.toByteArray()).pcm()).isEqualTo(Arrays.copyOfRange(plain, 44, plain.length));
    }

    @Test
    void takesWhatIsThereWhenTheSizeWasLeftUnset() {
        WavAudio audio = WavAudio.parse(Wavs.wav(1, 1, 16, 16_000, 3_200, 0xFFFFFFFFL));

        assertThat(audio.pcm()).hasSize(3_200);
    }

    @Test
    void dropsAHalfSample() {
        byte[] wav = Wavs.mono16(16_000, 0.1);
        byte[] odd = Arrays.copyOf(wav, wav.length + 1);

        assertThat(WavAudio.parse(odd).pcm()).hasSize(3_200);
    }

    @Test
    void refusesWhatIsNotAWav() {
        assertThatThrownBy(() -> WavAudio.parse("not audio at all".getBytes(StandardCharsets.US_ASCII)))
            .isInstanceOf(TranscriptionException.BadAudio.class).hasMessageContaining("not a WAV");
        assertThatThrownBy(() -> WavAudio.parse(new byte[0])).isInstanceOf(TranscriptionException.BadAudio.class);
        assertThatThrownBy(() -> WavAudio.parse(null)).isInstanceOf(TranscriptionException.BadAudio.class);
    }

    @Test
    void refusesAnythingButMonoSixteenBitPcm() {
        assertThatThrownBy(() -> WavAudio.parse(Wavs.wav(1, 2, 16, 16_000, 3_200, -1)))
            .isInstanceOf(TranscriptionException.BadAudio.class).hasMessageContaining("mono 16-bit");
        assertThatThrownBy(() -> WavAudio.parse(Wavs.wav(1, 1, 8, 16_000, 3_200, -1)))
            .isInstanceOf(TranscriptionException.BadAudio.class);
        assertThatThrownBy(() -> WavAudio.parse(Wavs.wav(3, 1, 16, 16_000, 3_200, -1)))
            .isInstanceOf(TranscriptionException.BadAudio.class);
    }

    @Test
    void refusesSampleRatesTranscribeDoesNotTake() {
        assertThatThrownBy(() -> WavAudio.parse(Wavs.wav(1, 1, 16, 4_000, 3_200, -1)))
            .isInstanceOf(TranscriptionException.BadAudio.class).hasMessageContaining("8000 to 48000");
        assertThatThrownBy(() -> WavAudio.parse(Wavs.wav(1, 1, 16, 96_000, 3_200, -1)))
            .isInstanceOf(TranscriptionException.BadAudio.class);
    }

    @Test
    void refusesEmptyAndOverlongAudio() {
        assertThatThrownBy(() -> WavAudio.parse(Wavs.mono16(16_000, 0)))
            .isInstanceOf(TranscriptionException.BadAudio.class).hasMessageContaining("no audio");
        assertThatThrownBy(() -> WavAudio.parse(Wavs.mono16(8_000, WavAudio.MAX_LENGTH.toSeconds() + 1)))
            .isInstanceOf(TranscriptionException.BadAudio.class).hasMessageContaining("at most 120 seconds");
    }

    @Test
    void refusesAudioBeforeItsFormat() {
        byte[] wav = Wavs.mono16(16_000, 0.1);
        byte[] swapped = new byte[wav.length];
        System.arraycopy(wav, 0, swapped, 0, 12);
        System.arraycopy(wav, 36, swapped, 12, wav.length - 36);
        System.arraycopy(wav, 12, swapped, 12 + wav.length - 36, 24);

        assertThatThrownBy(() -> WavAudio.parse(swapped))
            .isInstanceOf(TranscriptionException.BadAudio.class).hasMessageContaining("format chunk must come before");
    }
}
