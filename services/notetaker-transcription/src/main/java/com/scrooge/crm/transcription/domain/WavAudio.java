package com.scrooge.crm.transcription.domain;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Mono 16-bit PCM from a WAV file, as the meeting bot sends each window of a speaker's audio. Kept in memory only. Pure.
 */
public final class WavAudio {

    /** A bot window is at most 30 seconds; this leaves room and stays well under Transcribe's limits for one stream. */
    public static final Duration MAX_LENGTH = Duration.ofMinutes(2);
    static final int MIN_SAMPLE_RATE = 8_000;
    static final int MAX_SAMPLE_RATE = 48_000;
    private static final int PCM = 1;

    private final byte[] pcm;
    private final int sampleRate;

    private WavAudio(byte[] pcm, int sampleRate) {
        this.pcm = pcm;
        this.sampleRate = sampleRate;
    }

    /** The samples, little-endian, two bytes each. Not copied: read only. */
    public byte[] pcm() {
        return pcm;
    }

    public int sampleRate() {
        return sampleRate;
    }

    public double seconds() {
        return pcm.length / 2.0 / sampleRate;
    }

    /** Reads the RIFF header and the first {@code data} chunk; anything but mono 16-bit PCM is refused. */
    public static WavAudio parse(byte[] wav) {
        if (wav == null || wav.length < 12 || !tag(wav, 0).equals("RIFF") || !tag(wav, 8).equals("WAVE")) {
            throw new TranscriptionException.BadAudio("The file is not a WAV file");
        }
        ByteBuffer in = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        int rate = 0;
        boolean format = false;
        int at = 12;
        while (at + 8 <= wav.length) {
            String id = tag(wav, at);
            long size = Integer.toUnsignedLong(in.getInt(at + 4));
            int body = at + 8;
            if (id.equals("fmt ")) {
                if (size < 16 || body + 16 > wav.length) {
                    throw new TranscriptionException.BadAudio("The WAV format chunk is too short");
                }
                int encoding = Short.toUnsignedInt(in.getShort(body));
                int channels = Short.toUnsignedInt(in.getShort(body + 2));
                rate = in.getInt(body + 4);
                int bits = Short.toUnsignedInt(in.getShort(body + 14));
                if (encoding != PCM || channels != 1 || bits != 16) {
                    throw new TranscriptionException.BadAudio("Send mono 16-bit PCM audio");
                }
                if (rate < MIN_SAMPLE_RATE || rate > MAX_SAMPLE_RATE) {
                    throw new TranscriptionException.BadAudio("The sample rate must be from 8000 to 48000 Hz");
                }
                format = true;
            } else if (id.equals("data")) {
                if (!format) {
                    throw new TranscriptionException.BadAudio("The WAV format chunk must come before the audio");
                }
                // A writer that streams may leave the size unset; take what is there, in whole samples.
                int length = (int) Math.min(size, wav.length - body) & ~1;
                if (length == 0) {
                    throw new TranscriptionException.BadAudio("The file has no audio");
                }
                if (length / 2.0 / rate > MAX_LENGTH.toSeconds()) {
                    throw new TranscriptionException.BadAudio("Send at most " + MAX_LENGTH.toSeconds() + " seconds of audio at a time");
                }
                byte[] pcm = new byte[length];
                System.arraycopy(wav, body, pcm, 0, length);
                return new WavAudio(pcm, rate);
            }
            // Chunks are padded to an even length.
            long next = body + size + (size & 1);
            if (next > wav.length) {
                break;
            }
            at = (int) next;
        }
        throw new TranscriptionException.BadAudio("The file has no audio");
    }

    private static String tag(byte[] wav, int at) {
        return new String(wav, at, 4, StandardCharsets.US_ASCII);
    }
}
