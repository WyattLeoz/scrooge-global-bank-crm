package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditRecordPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Shows an Admin what one client audit event changed. The shared audit log keeps only who did what
 * and when; the field values stay encrypted in this service's own audit table, and only an Admin in
 * the event's legal entity can have them decrypted. Each look is itself audited as a client read.
 */
@Service
public class ClientAuditRecordService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Set<AuditAction> RECORD_CHANGES =
        Set.of(AuditAction.CREATE, AuditAction.UPDATE, AuditAction.DELETE, AuditAction.VERIFY);

    private final AuditRecordPort records;
    private final AuditOutboxPort audits;
    private final PayloadEncryptionPort encryption;
    private final ClientOperationAuthorizationService authorization;
    private final Clock clock;

    public ClientAuditRecordService(AuditRecordPort records, AuditOutboxPort audits,
        PayloadEncryptionPort encryption, ClientOperationAuthorizationService authorization, Clock clock) {
        this.records = records;
        this.audits = audits;
        this.encryption = encryption;
        this.authorization = authorization;
        this.clock = clock;
    }

    @Transactional
    public ClientAuditRecord get(UUID eventId, Actor actor, String correlationId) {
        if (eventId == null || actor == null) {
            throw new IllegalArgumentException("Event and actor are required");
        }
        Actor reader = authorization.reauthorizeRead(actor, actor.legalEntityId(), correlationId);
        if (!reader.isAdministrator()) {
            throw new ClientForbiddenException();
        }
        AuditEvent event = records.find(reader.legalEntityId(), eventId)
            .filter(found -> RECORD_CHANGES.contains(found.action()))
            .orElseThrow(DomainException::auditRecordNotFound);

        List<FieldChange> changes = changesOf(OBJECT_MAPPER.readTree(encryption.decrypt(event.changeData())));

        Instant now = clock.instant();
        UUID readId = UUID.randomUUID();
        String payload = OBJECT_MAPPER.writeValueAsString(new ReadPayload(event.clientId(), eventId));
        audits.append(new AuditEvent(readId, "audit:record-read:" + eventId + ":" + readId, correlationId,
            reader.legalEntityId(), reader.userId().toString(), event.clientId(), AuditAction.READ,
            AuditOutcome.SUCCESS, now, encryption.encrypt(payload)));

        return new ClientAuditRecord(event.eventId(), event.action(), changes, event.actorId(),
            event.clientId(), event.occurredAt());
    }

    /**
     * Field changes from a stored payload. Create, update and delete payloads list them; verification
     * payloads carry the outcome as plain fields; events recorded before values were kept have none.
     */
    static List<FieldChange> changesOf(JsonNode payload) {
        List<FieldChange> changes = new ArrayList<>();
        JsonNode listed = payload.path("changes");
        if (listed.isArray()) {
            for (JsonNode change : listed) {
                changes.add(new FieldChange(change.path("attribute").asText(),
                    text(change.path("before")), text(change.path("after"))));
            }
            return changes;
        }
        for (String attribute : List.of("verificationStatus", "result", "reasonCode")) {
            String value = text(payload.path(attribute));
            if (value != null) {
                changes.add(new FieldChange(attribute, null, value));
            }
        }
        return changes;
    }

    private static String text(JsonNode node) {
        return node.isNull() || node.isMissingNode() ? null : node.asText();
    }

    private record ReadPayload(UUID clientId, UUID auditRecordEventId) { }
}
