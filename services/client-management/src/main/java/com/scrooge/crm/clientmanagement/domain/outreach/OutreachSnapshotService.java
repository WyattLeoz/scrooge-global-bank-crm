package com.scrooge.crm.clientmanagement.domain.outreach;

import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.OutreachMachineIdentity;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class OutreachSnapshotService {
    public static final String FACTS_SCOPE = "client-management/outreach-facts.read";
    private final OutreachSnapshotStore store;
    private final String entity;

    public OutreachSnapshotService(OutreachSnapshotStore store,
            @Value("${crm.user-management.legal-entity-id}") String entity) {
        if (entity == null || entity.isBlank()) throw new IllegalArgumentException("Legal entity is required");
        this.store = store;
        this.entity = entity;
    }

    public OutreachSnapshot.Created create(OutreachMachineIdentity caller, UUID key) {
        requireEntity(caller);
        if (key == null) throw new SnapshotException(SnapshotException.Kind.INVALID_REQUEST);
        return store.capture(entity, caller.clientId(), key);
    }
    public OutreachSnapshot.Manifest manifest(OutreachMachineIdentity caller, UUID id) {
        requireEntity(caller);
        return store.manifest(entity, caller.clientId(), id);
    }
    public OutreachSnapshot.Page page(OutreachMachineIdentity caller, UUID id, UUID cursor, int size) {
        requireEntity(caller);
        if (size < 1 || size > 500) throw new SnapshotException(SnapshotException.Kind.INVALID_REQUEST);
        return store.page(entity, caller.clientId(), id, cursor, size);
    }
    private void requireEntity(OutreachMachineIdentity caller) {
        if (caller == null || !entity.equals(caller.legalEntityId()) || caller.clientId() == null
                || caller.clientId().isBlank()) throw new ClientForbiddenException();
    }
}
