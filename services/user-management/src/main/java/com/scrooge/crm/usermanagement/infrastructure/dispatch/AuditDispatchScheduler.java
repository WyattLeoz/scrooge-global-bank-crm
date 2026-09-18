package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;
import com.scrooge.crm.usermanagement.infrastructure.config.AuditProperties;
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
 * Runs the audit dispatcher on a fixed delay, on tasks that opted in.
 *
 * <p>Present only when {@code crm.audit.dispatcher-enabled=true}, and it carries
 * {@link EnableScheduling} itself, so an API task gets neither a scheduler thread nor a database
 * poll on its latency-critical path. The same image serves both roles.
 *
 * <p>Registered through {@link SchedulingConfigurer} rather than {@code @Scheduled} so the
 * interval comes from the typed {@link AuditProperties#pollInterval()} instead of a string
 * placeholder.
 *
 * <p>This is also where the operational alert is raised: every event that reaches FAILED is
 * logged at ERROR with its event ID only, and counted. The standing signal an alarm keys on is
 * the {@code status=FAILED} gauge from {@link AuditOutboxMetrics}.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "crm.audit.dispatcher-enabled", havingValue = "true")
public class AuditDispatchScheduler implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(AuditDispatchScheduler.class);

    /**
     * Bounds one run so a bottomless backlog cannot monopolise the scheduler thread; the next
     * run continues after the poll interval.
     */
    static final int MAX_BATCHES_PER_RUN = 20;

    private final AuditDispatchService dispatch;
    private final AuditProperties audit;
    private final MeterRegistry meters;

    public AuditDispatchScheduler(AuditDispatchService dispatch, AuditProperties audit, MeterRegistry meters) {
        this.dispatch = dispatch;
        this.audit = audit;
        this.meters = meters;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(this::dispatchPending, audit.pollInterval());
    }

    /** Drains while batches come back full. Never throws, so later runs still happen. */
    void dispatchPending() {
        for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
            AuditDispatchResult result;
            try {
                result = dispatch.dispatchBatch();
            } catch (RuntimeException failure) {
                // Class name only: a database exception message can quote bound values.
                log.error("Audit dispatch run aborted: {}", failure.getClass().getSimpleName());
                meters.counter("crm.audit.dispatch.aborted").increment();
                return;
            }
            record(result);
            if (!result.claimedFullBatch(audit.batchSize())) {
                return;
            }
        }
    }

    private void record(AuditDispatchResult result) {
        for (AuditSettlement settlement : AuditSettlement.values()) {
            int count = result.settled(settlement);
            if (count > 0) {
                meters.counter("crm.audit.delivery.settlements", "settlement", settlement.name()).increment(count);
            }
        }
        if (result.recoveredClaims() > 0) {
            log.warn("Recovered {} stale audit outbox claims from a dispatcher presumed dead",
                    result.recoveredClaims());
            meters.counter("crm.audit.dispatch.recovered-claims").increment(result.recoveredClaims());
        }
        for (UUID eventId : result.failedEventIds()) {
            log.error("Audit event {} is FAILED and retained until redrive", eventId);
        }
    }
}
