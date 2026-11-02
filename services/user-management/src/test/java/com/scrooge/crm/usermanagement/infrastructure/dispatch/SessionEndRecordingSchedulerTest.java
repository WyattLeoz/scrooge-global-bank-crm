package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.session.SessionEndRecorder;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

/** One scheduled run drains full batches, stops at a short one, and never throws. */
class SessionEndRecordingSchedulerTest {

    private final SessionEndRecorder recorder = mock(SessionEndRecorder.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final SessionEndRecordingScheduler scheduler = new SessionEndRecordingScheduler(recorder, meters);

    @Test
    void drainsWhileBatchesComeBackFull() {
        when(recorder.recordBatch()).thenReturn(SessionEndRecorder.BATCH_SIZE, SessionEndRecorder.BATCH_SIZE, 7);

        scheduler.recordEnded();

        verify(recorder, times(3)).recordBatch();
        assertThat(meters.counter("crm.session.ends.recorded").count()).isEqualTo(207);
    }

    @Test
    void aBottomlessBacklogIsBoundedPerRun() {
        when(recorder.recordBatch()).thenReturn(SessionEndRecorder.BATCH_SIZE);

        scheduler.recordEnded();

        verify(recorder, times(SessionEndRecordingScheduler.MAX_BATCHES_PER_RUN)).recordBatch();
    }

    @Test
    void aFailedRunIsCountedAndSwallowedSoTheNextRunStillHappens() {
        when(recorder.recordBatch()).thenThrow(new IllegalStateException("database unavailable"));

        scheduler.recordEnded();

        assertThat(meters.counter("crm.session.end-recording.aborted").count()).isEqualTo(1);
    }
}
