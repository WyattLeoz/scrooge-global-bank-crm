package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandSettlement;
import com.scrooge.crm.usermanagement.domain.identity.IdentityDispatchResult;
import com.scrooge.crm.usermanagement.infrastructure.config.IdentityProperties;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/**
 * When the identity-command dispatcher runs, and how one run drains the backlog.
 *
 * <p>The dispatch service is a Mockito mock, so nothing here reaches a database or a provider.
 */
class IdentityCommandDispatchSchedulerTest {

    private static final int BATCH_SIZE = 10;

    private static IdentityProperties properties() {
        return new IdentityProperties("us-east-1_TestPool", "us-east-1", null, BATCH_SIZE, Duration.ofSeconds(30),
                Duration.ofMinutes(15), 5, Duration.ofMinutes(2), Duration.ofSeconds(5), true);
    }

    private static IdentityDispatchResult claimed(int count) {
        return new IdentityDispatchResult(0, count, Map.of(), List.of());
    }

    @Nested
    class Activation {

        private final IdentityCommandDispatchService dispatch = mock(IdentityCommandDispatchService.class);

        private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withUserConfiguration(IdentityCommandDispatchScheduler.class)
                .withBean(IdentityCommandDispatchService.class, () -> dispatch)
                .withBean(IdentityProperties.class, IdentityCommandDispatchSchedulerTest::properties)
                .withBean(MeterRegistry.class, SimpleMeterRegistry::new);

        @Test
        void anApiTaskWithoutTheFlagGetsNoDispatcher() {
            runner.run(context -> assertThat(context).doesNotHaveBean(IdentityCommandDispatchScheduler.class));
        }

        @Test
        void aTaskThatOptsInGetsTheDispatcher() {
            when(dispatch.dispatchBatch()).thenReturn(claimed(0));

            runner.withPropertyValues("crm.identity.dispatcher-enabled=true")
                    .run(context -> assertThat(context).hasSingleBean(IdentityCommandDispatchScheduler.class));
        }
    }

    @Nested
    class Draining {

        private final IdentityCommandDispatchService dispatch = mock(IdentityCommandDispatchService.class);
        private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
        private final IdentityCommandDispatchScheduler scheduler =
                new IdentityCommandDispatchScheduler(dispatch, properties(), meters);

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

            verify(dispatch, times(IdentityCommandDispatchScheduler.MAX_BATCHES_PER_RUN)).dispatchBatch();
        }

        @Test
        void aFailedRunIsContainedSoTheNextRunStillHappens() {
            when(dispatch.dispatchBatch()).thenThrow(new IllegalStateException("database unavailable"));

            assertThatNoException().isThrownBy(scheduler::dispatchPending);

            assertThat(meters.counter("crm.identity.dispatch.aborted").count()).isEqualTo(1.0);
        }

        @Test
        void settlementsAndRecoveredClaimsBecomeCounters() {
            when(dispatch.dispatchBatch()).thenReturn(new IdentityDispatchResult(
                    2, 3, Map.of(IdentityCommandSettlement.COMPLETED, 2, IdentityCommandSettlement.FAILED, 1),
                    List.of(UUID.randomUUID())));

            scheduler.dispatchPending();

            assertThat(meters.counter("crm.identity.command.settlements", "settlement", "COMPLETED").count()).isEqualTo(2.0);
            assertThat(meters.counter("crm.identity.command.settlements", "settlement", "FAILED").count()).isEqualTo(1.0);
            assertThat(meters.counter("crm.identity.dispatch.recovered-claims").count()).isEqualTo(2.0);
        }
    }
}
