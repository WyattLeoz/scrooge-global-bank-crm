package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.domain.audit.AuditCallerForbiddenException;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionUnavailableException;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Records one ingestion attempt. Tags and log lines carry only the calling service,
 * a bounded outcome and the event ID; never payloads, actors or client identifiers.
 */
class AuditIngestionMetrics {

    static final String METRIC_NAME = "crm.audit.ingestion";
    private static final Logger log = LoggerFactory.getLogger(AuditIngestionMetrics.class);

    private final MeterRegistry meters;

    AuditIngestionMetrics(MeterRegistry meters) {
        this.meters = meters;
    }

    AuditDeliveryOutcome record(CallingService caller, UUID eventId, Supplier<AuditDeliveryOutcome> ingestion) {
        try {
            AuditDeliveryOutcome outcome = ingestion.get();
            count(caller, outcome.name());
            return outcome;
        } catch (AuditIngestionConflictException conflict) {
            count(caller, "CONFLICTED");
            log.error("Audit ingestion integrity conflict source={} eventId={}; stored event preserved", caller, eventId);
            throw conflict;
        } catch (AuditIngestionUnavailableException unavailable) {
            count(caller, "UNAVAILABLE");
            log.warn("Audit ingestion store unavailable source={} eventId={}", caller, eventId);
            throw unavailable;
        } catch (AuditCallerForbiddenException forbidden) {
            count(caller, "FORBIDDEN");
            log.warn("Audit ingestion forbidden source={} eventId={}", caller, eventId);
            throw forbidden;
        } catch (IllegalArgumentException rejected) {
            count(caller, "REJECTED");
            log.warn("Audit ingestion rejected an invalid event source={} eventId={}", caller, eventId);
            throw rejected;
        }
    }

    private void count(CallingService caller, String outcome) {
        meters.counter(METRIC_NAME, "source", String.valueOf(caller), "outcome", outcome).increment();
    }
}
