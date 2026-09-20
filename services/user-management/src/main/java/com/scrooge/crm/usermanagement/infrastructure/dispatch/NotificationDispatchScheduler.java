package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import com.scrooge.crm.usermanagement.domain.notification.NotificationDispatchService;
import com.scrooge.crm.usermanagement.infrastructure.config.NotificationDispatchProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;

/** Opt-in worker that drains durable email-change notifications away from API tasks. */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(name = "crm.notification.dispatcher-enabled", havingValue = "true")
public class NotificationDispatchScheduler implements SchedulingConfigurer {
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatchScheduler.class);
    private final NotificationDispatchService dispatch;
    private final NotificationDispatchProperties properties;

    public NotificationDispatchScheduler(NotificationDispatchService dispatch, NotificationDispatchProperties properties) {
        this.dispatch = dispatch;
        this.properties = properties;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(this::dispatchPending, properties.pollInterval());
    }

    void dispatchPending() {
        try {
            dispatch.dispatchBatch();
        } catch (RuntimeException failure) {
            log.error("Notification dispatch run aborted: {}", failure.getClass().getSimpleName());
        }
    }
}
