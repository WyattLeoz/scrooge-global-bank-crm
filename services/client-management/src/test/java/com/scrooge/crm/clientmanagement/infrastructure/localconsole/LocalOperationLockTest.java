package com.scrooge.crm.clientmanagement.infrastructure.localconsole;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LocalOperationLockTest {

    @Test
    void runsAndReturnsTheActionResult() {
        assertThat(new LocalOperationLock().exclusive(() -> "done")).isEqualTo("done");
    }

    @Test
    void refusesAConcurrentOperationInsteadOfQueueing() throws Exception {
        LocalOperationLock lock = new LocalOperationLock();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread holder = new Thread(() -> lock.exclusive(() -> {
            entered.countDown();
            try {
                release.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }));
        holder.start();
        assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();

        assertThatThrownBy(() -> lock.exclusive(() -> "second"))
            .isInstanceOf(LocalOperationInProgressException.class);

        release.countDown();
        holder.join(2000);
        assertThat(lock.locked()).isFalse();
    }
}
