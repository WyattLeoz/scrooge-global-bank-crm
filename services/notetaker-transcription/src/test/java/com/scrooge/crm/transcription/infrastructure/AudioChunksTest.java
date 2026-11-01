package com.scrooge.crm.transcription.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Subscriber;
import org.reactivestreams.Subscription;
import software.amazon.awssdk.services.transcribestreaming.model.AudioEvent;
import software.amazon.awssdk.services.transcribestreaming.model.AudioStream;

class AudioChunksTest {

    /** Asks for one chunk at a time from inside onNext, as the SDK's sequential subscriber does. */
    static final class OneByOne implements Subscriber<AudioStream> {

        final List<Integer> sizes = new ArrayList<>();
        final List<Throwable> errors = new ArrayList<>();
        boolean complete;
        Subscription subscription;
        int cancelAfter = Integer.MAX_VALUE;

        @Override
        public void onSubscribe(Subscription s) {
            subscription = s;
            s.request(1);
        }

        @Override
        public void onNext(AudioStream event) {
            sizes.add(((AudioEvent) event).audioChunk().asByteArray().length);
            if (sizes.size() >= cancelAfter) {
                subscription.cancel();
                return;
            }
            subscription.request(1);
        }

        @Override
        public void onError(Throwable t) {
            errors.add(t);
        }

        @Override
        public void onComplete() {
            complete = true;
        }
    }

    @Test
    void sendsHundredMillisecondChunksThenCompletes() {
        OneByOne subscriber = new OneByOne();

        new AudioChunks(new byte[7_000], AudioChunks.hundredMillis(16_000)).subscribe(subscriber);

        assertThat(subscriber.sizes).containsExactly(3_200, 3_200, 600);
        assertThat(subscriber.complete).isTrue();
        assertThat(subscriber.errors).isEmpty();
    }

    @Test
    void sendsNoMoreThanAskedFor() {
        List<Integer> sizes = new ArrayList<>();
        Subscription[] held = new Subscription[1];
        new AudioChunks(new byte[10], 2).subscribe(new Subscriber<>() {
            @Override
            public void onSubscribe(Subscription s) {
                held[0] = s;
            }

            @Override
            public void onNext(AudioStream event) {
                sizes.add(((AudioEvent) event).audioChunk().asByteArray().length);
            }

            @Override
            public void onError(Throwable t) {
            }

            @Override
            public void onComplete() {
                sizes.add(-1);
            }
        });

        assertThat(sizes).isEmpty();
        held[0].request(2);
        assertThat(sizes).containsExactly(2, 2);
        held[0].request(Long.MAX_VALUE);
        held[0].request(Long.MAX_VALUE);
        assertThat(sizes).containsExactly(2, 2, 2, 2, 2, -1);
    }

    @Test
    void stopsWhenCancelled() {
        OneByOne subscriber = new OneByOne();
        subscriber.cancelAfter = 2;

        new AudioChunks(new byte[100], 10).subscribe(subscriber);

        assertThat(subscriber.sizes).hasSize(2);
        assertThat(subscriber.complete).isFalse();
    }

    @Test
    void refusesANonPositiveRequestAndAnOddChunk() {
        List<Throwable> errors = new ArrayList<>();
        new AudioChunks(new byte[10], 2).subscribe(new Subscriber<>() {
            @Override
            public void onSubscribe(Subscription s) {
                s.request(0);
            }

            @Override
            public void onNext(AudioStream event) {
            }

            @Override
            public void onError(Throwable t) {
                errors.add(t);
            }

            @Override
            public void onComplete() {
            }
        });

        assertThat(errors).singleElement().isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AudioChunks(new byte[10], 3)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void chunksHoldWholeSamplesAtEveryRate() {
        assertThat(AudioChunks.hundredMillis(16_000)).isEqualTo(3_200);
        assertThat(AudioChunks.hundredMillis(44_100)).isEqualTo(8_820);
        assertThat(AudioChunks.hundredMillis(8_000) % 2).isZero();
    }
}
