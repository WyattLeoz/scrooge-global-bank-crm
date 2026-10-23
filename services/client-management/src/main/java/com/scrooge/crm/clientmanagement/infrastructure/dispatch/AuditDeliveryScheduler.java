package com.scrooge.crm.clientmanagement.infrastructure.dispatch;

import java.time.Duration;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/**
 * Runs one {@link AuditDeliveryDispatcher} with a fixed delay between runs. Each outbox has its own
 * scheduler bean, enabled by its own {@code crm.client.<outbox>.dispatcher.enabled} flag.
 */
public class AuditDeliveryScheduler implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(AuditDeliveryScheduler.class);

    private final String name;
    private final AuditDeliveryDispatcher<?> dispatcher;
    private final Duration interval;

    /** @param name the outbox name in log lines, for example {@code "Account audit"} */
    public AuditDeliveryScheduler(String name, AuditDeliveryDispatcher<?> dispatcher, Duration interval) {
        this.name = name;
        this.dispatcher = dispatcher;
        this.interval = interval;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(this::run, interval);
    }

    public void run() {
        try {
            int dispatched = dispatcher.dispatchPending();
            if (dispatched > 0) {
                log.debug("{} scheduler dispatched {} events", name, dispatched);
            }
        } catch (Exception failure) {
            log.error("Error in scheduled {} dispatcher run: {}", name.toLowerCase(Locale.ROOT), failure.getMessage(),
                failure);
        }
    }
}
