package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandDispatchService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandSettlement;
import com.scrooge.crm.usermanagement.domain.identity.IdentityDispatchResult;
import com.scrooge.crm.usermanagement.infrastructure.config.IdentityProperties;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Runs the identity-command dispatcher on a fixed delay, on tasks that opted in.
 *
 * <p>Present only when {@code crm.identity.dispatcher-enabled=true}, and it carries
 * {@link EnableScheduling} itself, so an API task gets neither a scheduler thread nor a database poll
 * on its latency-critical path. The same image serves both roles, exactly as for
 * {@link AuditDispatchScheduler}.
 *
 * <p>Every command that reaches FAILED is logged at ERROR with its command ID only, and counted. The
 * standing alert signals are the gauges in {@link IdentityCommandMetrics}: FAILED commands, and
 * pending commands overdue for an operator.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "crm.identity.dispatcher-enabled", havingValue = "true")
public class IdentityCommandDispatchScheduler implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(IdentityCommandDispatchScheduler.class);

    /** Bounds one run so a bottomless backlog cannot monopolise the scheduler thread. */
    static final int MAX_BATCHES_PER_RUN = 20;

    private final IdentityCommandDispatchService dispatch;
    private final IdentityProperties identity;
    private final MeterRegistry meters;

    public IdentityCommandDispatchScheduler(
            IdentityCommandDispatchService dispatch, IdentityProperties identity, MeterRegistry meters) {
        this.dispatch = dispatch;
        this.identity = identity;
        this.meters = meters;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(this::dispatchPending, identity.pollInterval());
    }

    /** Drains while batches come back full. Never throws, so later runs still happen. */
    void dispatchPending() {
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            IdentityDispatchResult result;
            try {
                result = dispatch.dispatchBatch();
            } catch (RuntimeException failure) {
                // Class name only: a database exception message can quote bound values.
                log.error("Identity command dispatch run aborted: {}", failure.getClass().getSimpleName());
                meters.counter("crm.identity.dispatch.aborted").increment();
                return;
            }
            record(result);
            if (!result.claimedFullBatch(identity.batchSize())) {
                return;
            }
        }
    }

    private void record(IdentityDispatchResult result) {
        for (IdentityCommandSettlement settlement : IdentityCommandSettlement.values()) {
            int count = result.settled(settlement);
            if (count > 0) {
                meters.counter("crm.identity.command.settlements", "settlement", settlement.name()).increment(count);
            }
        }
        if (result.recoveredClaims() > 0) {
            log.warn("Recovered {} stale identity command claims from a dispatcher presumed dead", result.recoveredClaims());
            meters.counter("crm.identity.dispatch.recovered-claims").increment(result.recoveredClaims());
        }
        for (UUID commandId : result.failedCommandIds()) {
            log.error("Identity command {} is FAILED and retained for an operator", commandId);
        }
    }
}
