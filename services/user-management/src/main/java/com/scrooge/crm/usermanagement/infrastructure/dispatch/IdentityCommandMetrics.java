package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutboxRepository;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandPolicy;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandStatus;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Backlog gauges for the identity-command outbox.
 *
 * <p>Registered on <b>every</b> task, not only dispatcher tasks, so a deployment that enables the
 * dispatcher nowhere is visible as a climbing PENDING count - otherwise invited users would silently
 * never be provisioned and deleted users would stay enabled at the provider.
 *
 * <p>Transient failures retry indefinitely, so FAILED alone cannot show a provider that has been
 * down for hours. {@code crm.identity.commands.overdue} counts pending commands that have spent at
 * least {@link IdentityCommandPolicy#alertAfterAttempts()} attempts; it and the FAILED gauge are the
 * alert signals. Alarm thresholds and wiring belong to UM-025.
 */
@Component
public class IdentityCommandMetrics implements MeterBinder {

    private final IdentityCommandOutboxRepository outbox;
    private final IdentityCommandPolicy policy;

    public IdentityCommandMetrics(IdentityCommandOutboxRepository outbox, IdentityCommandPolicy policy) {
        this.outbox = outbox;
        this.policy = policy;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        for (IdentityCommandStatus status : List.of(IdentityCommandStatus.PENDING, IdentityCommandStatus.FAILED)) {
            Gauge.builder("crm.identity.commands", outbox, repository -> repository.countByStatus(status))
                    .tag("status", status.name())
                    .description("Identity commands by status")
                    .register(registry);
        }
        Gauge.builder("crm.identity.commands.overdue", outbox,
                        repository -> repository.countPendingWithAttemptsAtLeast(policy.alertAfterAttempts()))
                .description("Pending identity commands that have exhausted the alert threshold of attempts")
                .register(registry);
    }
}
