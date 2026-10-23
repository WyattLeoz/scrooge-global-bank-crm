package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import org.springframework.stereotype.Service;

/** Validates and appends canonical events received from authenticated CRM services. */
@Service
public class AuditIngestionService {

    private final CanonicalAuditStorePort store;
    private final AuditOwnerPolicy owner;

    public AuditIngestionService(CanonicalAuditStorePort store, AuditOwnerPolicy owner) {
        this.store = store;
        this.owner = owner;
    }

    public AuditDeliveryOutcome ingest(CallingService caller, AuditIngestionCommand request) {
        AuditSourceService source = AuditSourceService.from(caller);
        if (request.schemaVersion() != CanonicalAuditEvent.CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported audit schema version");
        }
        if (!owner.legalEntityId().equals(request.legalEntityId())) {
            throw new ProblemException(Problem.FORBIDDEN);
        }

        CanonicalAuditPayload payload = payloadOf(request.encryptedKeyId(), request.encryptedCiphertext(),
                request.sanitizedPayload());
        CanonicalAuditEvent event = CanonicalAuditEvent.create(
                request.eventId(), request.idempotencyKey(), source, request.legalEntityId(),
                request.correlationId(), request.actorId(), request.userId(), request.clientId(),
                request.accountId(), request.transactionId(), request.action(), request.outcome(),
                request.reasonCode(), request.occurredAt(), payload);

        AuditDeliveryOutcome outcome = store.deliver(event);
        if (outcome == AuditDeliveryOutcome.CONFLICTED) {
            throw new ProblemException(Problem.AUDIT_EVENT_CONFLICT, event.eventId());
        }
        if (outcome == AuditDeliveryOutcome.UNAVAILABLE) {
            throw new ProblemException(Problem.AUDIT_INGESTION_UNAVAILABLE);
        }
        return outcome;
    }

    private CanonicalAuditPayload payloadOf(String keyId, byte[] ciphertext, String sanitizedPayload) {
        if (sanitizedPayload != null) {
            if (keyId != null || ciphertext != null) {
                throw new IllegalArgumentException("sanitized and encrypted payloads are mutually exclusive");
            }
            if (sanitizedPayload.length() > 4096) {
                throw new IllegalArgumentException("sanitized payload exceeds the configured maximum");
            }
            return new CanonicalAuditPayload.Sanitized(sanitizedPayload);
        }
        if (keyId == null && ciphertext == null) {
            return CanonicalAuditPayload.none();
        }
        if (keyId == null || ciphertext == null) {
            throw new IllegalArgumentException("encrypted payload key and ciphertext must be supplied together");
        }
        if (ciphertext.length > owner.maxEncryptedPayloadBytes()) {
            throw new IllegalArgumentException("encrypted payload exceeds the configured maximum");
        }
        return new CanonicalAuditPayload.Encrypted(keyId, ciphertext);
    }
}
