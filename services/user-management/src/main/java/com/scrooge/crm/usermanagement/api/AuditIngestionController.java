package com.scrooge.crm.usermanagement.api;

import com.scrooge.crm.usermanagement.api.dto.IngestAuditEventRequest;
import com.scrooge.crm.usermanagement.api.dto.IngestAuditEventResponse;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionCommand;
import com.scrooge.crm.usermanagement.domain.audit.AuditIngestionService;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Metrics;
import jakarta.validation.Valid;
import java.util.Base64;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Machine-only append endpoint for the User Management-owned shared audit store. */
@RestController
@RequestMapping(path = "/internal/v1/audit-events", produces = MediaType.APPLICATION_JSON_VALUE)
public class AuditIngestionController {

    private final AuditIngestionService ingestion;
    private final AuditIngestionMetrics metrics;

    public AuditIngestionController(AuditIngestionService ingestion, ObjectProvider<MeterRegistry> meters) {
        this.ingestion = ingestion;
        this.metrics = new AuditIngestionMetrics(meters.getIfAvailable(() -> Metrics.globalRegistry));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<IngestAuditEventResponse> ingest(
            @AuthenticationPrincipal CallingService caller,
            @Valid @RequestBody IngestAuditEventRequest request) {
        AuditDeliveryOutcome outcome = metrics.record(caller, request.eventId(),
                () -> ingestion.ingest(caller, commandOf(request)));
        HttpStatus status = outcome == AuditDeliveryOutcome.ACCEPTED ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status)
                .body(new IngestAuditEventResponse(request.eventId(), outcome.name()));
    }

    private static AuditIngestionCommand commandOf(IngestAuditEventRequest request) {
        String keyId = request.encryptedPayload() == null ? null : request.encryptedPayload().keyId();
        byte[] ciphertext = null;
        if (request.encryptedPayload() != null) {
            try {
                ciphertext = Base64.getDecoder().decode(request.encryptedPayload().ciphertext());
            } catch (IllegalArgumentException malformed) {
                throw new IllegalArgumentException("encrypted payload ciphertext must be base64", malformed);
            }
        }
        return new AuditIngestionCommand(request.schemaVersion(), request.eventId(), request.idempotencyKey(), request.legalEntityId(),
                request.correlationId(), request.actorId(), request.userId(), request.clientId(), request.accountId(),
                request.transactionId(), request.action(), request.outcome(), request.reasonCode(), request.occurredAt(),
                keyId, ciphertext, request.sanitizedPayload());
    }
}
