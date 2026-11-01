package com.scrooge.crm.transcription.infrastructure;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.reactivestreams.Publisher;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.transcribestreaming.model.AudioEvent;
import software.amazon.awssdk.services.transcribestreaming.model.AudioStream;

/**
 * One window's PCM as Transcribe audio events of equal size (the last may be shorter), as fast as Transcribe asks for
 * them. Transcribe's guide asks for pacing near real time only because of signing on streams over 5 minutes; a window
 * is at most 2 minutes, and the bot waits 30 seconds for its words.
 */
final class AudioChunks implements Publisher<AudioStream> {

    private final byte[] pcm;
    private final int chunkBytes;

    /** @param chunkBytes an even number, so no sample is split */
    AudioChunks(byte[] pcm, int chunkBytes) {
        if (chunkBytes <= 0 || chunkBytes % 2 != 0) {
            throw new IllegalArgumentException("chunkBytes must be a positive even number");
        }
        this.pcm = pcm;
        this.chunkBytes = chunkBytes;
    }

    /** 100 ms of 16-bit mono audio, inside the 50–200 ms Transcribe recommends. */
    static int hundredMillis(int sampleRate) {
        return Math.max(2, sampleRate / 10 * 2);
    }

    @Override
    public void subscribe(Subscriber<? super AudioStream> subscriber) {
        subscriber.onSubscribe(new Chunks(subscriber));
    }

    private final class Chunks implements Subscription {

        private final Subscriber<? super AudioStream> subscriber;
        private final AtomicLong demand = new AtomicLong();
        private final AtomicBoolean emitting = new AtomicBoolean();
        private volatile boolean stopped;
        private int offset;

        Chunks(Subscriber<? super AudioStream> subscriber) {
            this.subscriber = subscriber;
        }

        @Override
        public void request(long n) {
            if (n <= 0) {
                stopped = true;
                subscriber.onError(new IllegalArgumentException("Reactive Streams 3.9: request a positive number"));
                return;
            }
            demand.accumulateAndGet(n, (have, more) -> have + more < 0 ? Long.MAX_VALUE : have + more);
            emit();
        }

        /** One thread emits at a time; a request made while it does (even from onNext) is picked up by its loop. */
        private void emit() {
            do {
                if (!emitting.compareAndSet(false, true)) {
                    return;
                }
                try {
                    while (!stopped && demand.get() > 0 && offset < pcm.length) {
                        int end = Math.min(offset + chunkBytes, pcm.length);
                        byte[] chunk = Arrays.copyOfRange(pcm, offset, end);
                        offset = end;
                        demand.decrementAndGet();
                        subscriber.onNext(AudioEvent.builder().audioChunk(SdkBytes.fromByteArrayUnsafe(chunk)).build());
                    }
                    if (!stopped && offset >= pcm.length) {
                        stopped = true;
                        subscriber.onComplete();
                    }
                } finally {
                    emitting.set(false);
                }
            } while (!stopped && demand.get() > 0 && offset < pcm.length);
        }

        @Override
        public void cancel() {
            stopped = true;
        }
    }
}
