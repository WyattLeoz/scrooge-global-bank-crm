package com.scrooge.crm.transcription;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** WAV files as the meeting bot writes them: a 44-byte header, then little-endian samples. */
public final class Wavs {

    private Wavs() {
    }

    public static byte[] mono16(int sampleRate, double seconds) {
        return wav(1, 1, 16, sampleRate, (int) Math.round(sampleRate * seconds) * 2, -1);
    }

    /** @param declaredSize the data chunk's size field; -1 for the true size */
    public static byte[] wav(int encoding, int channels, int bits, int sampleRate, int dataBytes, long declaredSize) {
        ByteBuffer out = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        out.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(36 + dataBytes).put("WAVE".getBytes(StandardCharsets.US_ASCII));
        out.put("fmt ".getBytes(StandardCharsets.US_ASCII)).putInt(16).putShort((short) encoding).putShort((short) channels)
            .putInt(sampleRate).putInt(sampleRate * channels * bits / 8).putShort((short) (channels * bits / 8)).putShort((short) bits);
        out.put("data".getBytes(StandardCharsets.US_ASCII)).putInt((int) (declaredSize < 0 ? dataBytes : declaredSize));
        for (int i = 0; i < dataBytes / 2; i++) {
            out.putShort((short) (i % 200 - 100));
        }
        return out.array();
    }
}
