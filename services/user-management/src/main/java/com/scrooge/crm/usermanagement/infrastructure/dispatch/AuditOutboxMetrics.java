package com.scrooge.crm.usermanagement.infrastructure.dispatch;

import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Backlog gauges for the audit delivery journal.
 *
 * <p>Registered on <b>every</b> task, not only dispatcher tasks. That is what makes the silent
 * failure mode visible: a deployment that enables the dispatcher nowhere delivers no audit
 * events at all, and only a gauge that exists without a dispatcher shows the PENDING count
 * climbing. The FAILED gauge is the standing signal for the spec's operational alert.
 *
 * <p>Each gauge is a count query evaluated when the registry is read, served by the partial
 * {@code ix_audit_outbox_dispatch} index. Alarm thresholds and wiring belong to UM-025.
 */
@Component
public class AuditOutboxMetrics implements MeterBinder {

    private final AuditOutboxRepository outbox;

    public AuditOutboxMetrics(AuditOutboxRepository outbox) {
        this.outbox = outbox;
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        for (AuditOutboxStatus status : List.of(AuditOutboxStatus.PENDING, AuditOutboxStatus.FAILED)) {
            Gauge.builder("crm.audit.outbox.records", outbox, repository -> repository.countByStatus(status))
                    .tag("status", status.name())
                    .description("Audit outbox records by delivery status")
                    .register(registry);
        }
    }
}
