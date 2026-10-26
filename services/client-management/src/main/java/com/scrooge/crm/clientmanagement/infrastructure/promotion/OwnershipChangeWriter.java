package com.scrooge.crm.clientmanagement.infrastructure.promotion;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Shared ownership mutation and audit, executed only under the caller's assignment/client locks. */
@Component
public class OwnershipChangeWriter {
    private final ClientRepository clients;
    private final AuditOutboxPort audits;
    private final PayloadEncryptionPort encryption;
    private final Clock clock;

    public OwnershipChangeWriter(ClientRepository clients, AuditOutboxPort audits, PayloadEncryptionPort encryption, Clock clock) {
        this.clients = clients;
        this.audits = audits;
        this.encryption = encryption;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void transfer(List<Client> held, String entity, UUID source, UUID target, UUID actor, String correlationId) {
        var now = clock.instant();
        held.forEach(client -> client.transferOwnership(target.toString(), now));
        clients.saveAllAndFlush(held);
        for (Client client : held) {
            UUID eventId = UUID.randomUUID();
            String payload = "{\"clientId\":\"" + client.clientId().value()
                    + "\",\"changes\":[{\"attribute\":\"owningAgentId\",\"before\":\"" + source
                    + "\",\"after\":\"" + target + "\"}]}";
            audits.append(new AuditEvent(eventId, "audit:transfer:" + client.clientId().value() + ":" + eventId,
                    correlationId, entity, actor.toString(), client.clientId().value(), AuditAction.UPDATE,
                    AuditOutcome.SUCCESS, now, encryption.encrypt(payload)));
        }
    }
}
