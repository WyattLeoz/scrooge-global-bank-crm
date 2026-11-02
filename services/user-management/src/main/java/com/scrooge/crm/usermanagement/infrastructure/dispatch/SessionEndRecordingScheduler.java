package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import com.scrooge.crm.usermanagement.domain.session.SessionEndRecorder;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Sweeps for sessions that are over every minute and records each one's end.
 *
 * <p>On by default on every task, because concurrent recorders are safe: each batch is claimed
 * with {@code FOR UPDATE SKIP LOCKED}. {@code crm.session-end-recording.enabled=false} turns it
 * off, which tests do so that a sweep never races their own assertions.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "crm.session-end-recording.enabled", havingValue = "true", matchIfMissing = true)
public class SessionEndRecordingScheduler implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(SessionEndRecordingScheduler.class);

    static final Duration INTERVAL = Duration.ofSeconds(60);

    /** Bounds one run, as the audit dispatcher does; the next run continues a minute later. */
    static final int MAX_BATCHES_PER_RUN = 20;

    private final SessionEndRecorder recorder;
    private final MeterRegistry meters;

    public SessionEndRecordingScheduler(SessionEndRecorder recorder, MeterRegistry meters) {
        this.recorder = recorder;
        this.meters = meters;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(
                new FixedDelayTask(this::recordEnded, INTERVAL, INTERVAL));
    }

    /** Drains while batches come back full. Never throws, so later runs still happen. */
    void recordEnded() {
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            int recorded;
            try {
                recorded = recorder.recordBatch();
            } catch (RuntimeException failure) {
                // Class name only: a database exception message can quote bound values.
                log.error("Session end recording run aborted: {}", failure.getClass().getSimpleName());
                meters.counter("crm.session.end-recording.aborted").increment();
                return;
            }
            if (recorded > 0) {
                meters.counter("crm.session.ends.recorded").increment(recorded);
            }
            if (recorded < SessionEndRecorder.BATCH_SIZE) {
                return;
            }
        }
    }
}
