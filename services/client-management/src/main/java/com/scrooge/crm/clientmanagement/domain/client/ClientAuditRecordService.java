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
 * Shows an Admin one client audit event in the Appendix 2 shape. The shared audit log keeps only who
 * did what and when; the field values stay encrypted in this service's own audit table, and only an
 * Admin in the event's legal entity can have them decrypted. An update or verification lists each
 * changed field; a create, read or delete names the Client ID. Each look is itself audited as a client
 * read.
 */
@Service
public class ClientAuditRecordService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Set<AuditAction> RECORD_ACTIONS =
        Set.of(AuditAction.CREATE, AuditAction.READ, AuditAction.UPDATE, AuditAction.DELETE, AuditAction.VERIFY);
    /** Appendix 2: a create, read or delete names the client, not each field. */
    static final String CLIENT_ID_ATTRIBUTE = "clientId";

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
            .filter(found -> RECORD_ACTIONS.contains(found.action()))
            .orElseThrow(DomainException::auditRecordNotFound);

        List<FieldChange> changes = switch (event.action()) {
            case CREATE, READ, DELETE -> List.of(clientIdChange(event.action(), event.clientId()));
            default -> changesOf(OBJECT_MAPPER.readTree(encryption.decrypt(event.changeData())));
        };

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
     * The Client ID as the one attribute, as Appendix 2 lays out a create, read or delete: empty before
     * and the ID after for a create, the reverse for a delete, and the ID on both sides for a read, which
     * changes nothing. The stored payload still holds every field a create or delete recorded; it stays
     * encrypted and is not shown.
     */
    static FieldChange clientIdChange(AuditAction action, UUID clientId) {
        String id = clientId.toString();
        return switch (action) {
            case CREATE -> new FieldChange(CLIENT_ID_ATTRIBUTE, null, id);
            case DELETE -> new FieldChange(CLIENT_ID_ATTRIBUTE, id, null);
            case READ -> new FieldChange(CLIENT_ID_ATTRIBUTE, id, id);
            default -> throw new IllegalArgumentException("Only a create, read or delete names the client alone");
        };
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
