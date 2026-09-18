package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * When the dispatcher runs, and how one run drains the backlog.
 *
 * <p>The dispatch service is a Mockito mock, so nothing here reaches a database or a store.
 */
class AuditDispatchSchedulerTest {

    private static final int BATCH_SIZE = 25;

    private static AuditProperties properties() {
        return new AuditProperties("crm_audit_event", "ap-southeast-1", null, BATCH_SIZE, 3,
                Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofSeconds(5), true);
    }

    private static AuditDispatchResult claimed(int count) {
        return new AuditDispatchResult(0, count, Map.of(), List.of());
    }

    @Nested
    class Activation {

        private final AuditDispatchService dispatch = mock(AuditDispatchService.class);

        private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(AuditDispatchScheduler.class)
                .withBean(AuditDispatchService.class, () -> dispatch)
                .withBean(AuditProperties.class, AuditDispatchSchedulerTest::properties)
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new);

        @Test
        void anApiTaskWithoutTheFlagGetsNoDispatcher() {
            runner.run(context -> assertThat(context).doesNotHaveBean(AuditDispatchScheduler.class));
        }

        @Test
        void aTaskThatOptsInGetsTheDispatcher() {
            when(dispatch.dispatchBatch()).thenReturn(claimed(0));

            runner.withPropertyValues("crm.audit.dispatcher-enabled=true")
                    .run(context -> assertThat(context).hasSingleBean(AuditDispatchScheduler.class));
        }
    }

    @Nested
    class Draining {

        private final AuditDispatchService dispatch = mock(AuditDispatchService.class);
        private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
        private final AuditDispatchScheduler scheduler = new AuditDispatchScheduler(dispatch, properties(), meters);

        @Test
        void keepsDispatchingWhileBatchesComeBackFull() {
            when(dispatch.dispatchBatch()).thenReturn(claimed(BATCH_SIZE), claimed(BATCH_SIZE), claimed(3));

            scheduler.dispatchPending();

            verify(dispatch, times(3)).dispatchBatch();
        }

        @Test
        void stopsAtTheBatchCapWhateverTheBacklog() {
            when(dispatch.dispatchBatch()).thenReturn(claimed(BATCH_SIZE));

            scheduler.dispatchPending();

            verify(dispatch, times(AuditDispatchScheduler.MAX_BATCHES_PER_RUN)).dispatchBatch();
        }

        @Test
        void aFailedRunIsContainedSoTheNextRunStillHappens() {
            when(dispatch.dispatchBatch()).thenThrow(new IllegalStateException("database unavailable"));

            assertThatNoException().isThrownBy(scheduler::dispatchPending);

            assertThat(meters.counter("crm.audit.dispatch.aborted").count()).isEqualTo(1.0);
        }

        @Test
        void settlementsBecomeCountersTaggedBySettlement() {
            when(dispatch.dispatchBatch()).thenReturn(new AuditDispatchResult(
                    0, 3, Map.of(AuditSettlement.DELIVERED, 2, AuditSettlement.FAILED, 1), List.of()));

            scheduler.dispatchPending();

            assertThat(meters.counter("crm.audit.delivery.settlements", "settlement", "DELIVERED").count())
                    .isEqualTo(2.0);
            assertThat(meters.counter("crm.audit.delivery.settlements", "settlement", "FAILED").count())
                    .isEqualTo(1.0);
        }
    }
}
