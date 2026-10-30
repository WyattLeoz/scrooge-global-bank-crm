package com.scrooge.crm.engagementoutreach.domain.access;

import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.ClientLifecycle;
import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Client ownership for reads (spec §11.2): the client's snapshot names its owning agent. A
 * per-row call to Client Management is not feasible for lists, so reads trust the snapshot and
 * a reassignment takes effect at the next sync. Writes re-check with Client Management (step 19).
 */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class ClientAccessService {

    private static final Logger LOG = LoggerFactory.getLogger(ClientAccessService.class);

    private final ClientProfileSnapshotRepository snapshots;
    private final ClientAccessPort access;
    private final OutreachEntity entity;

    public ClientAccessService(ClientProfileSnapshotRepository snapshots, ClientAccessPort access, OutreachEntity entity) {
        this.snapshots = snapshots;
        this.access = access;
        this.entity = entity;
    }

    /**
     * Ownership for a write on one client: the client must be known locally, and the
     * {@link ClientAccessPort} must allow it now (Client Management in integrated mode). A refusal
     * looks the same as a missing client; an unavailable decision is a 503 and nothing is written.
     */
    @Transactional(readOnly = true)
    public ClientProfileSnapshot requireOwnedForWrite(String callerId, UUID clientId) {
        ClientProfileSnapshot snapshot = snapshots.findById(clientId)
                .orElseThrow(() -> new ClientNotFoundException(clientId));
        if (!access.mayRecordOutreach(callerId, clientId)) {
            LOG.warn("Client write DENIED: caller={} client={}", callerId, clientId);
            throw new ClientNotFoundException(clientId);
        }
        return snapshot;
    }

    /** Non-throwing denial for internal runners; dependency errors still fail closed. */
    @Transactional(readOnly = true)
    public boolean mayWrite(String callerId, UUID clientId) {
        return snapshots.findById(clientId).isPresent() && access.mayRecordOutreach(callerId,clientId);
    }

    /**
     * The caller's accessible client. Integrated deletion revokes reads when published, while
     * retained tombstones/history remain available to internal reconciliation. Demo is unchanged.
     */
    @Transactional(readOnly = true)
    public ClientProfileSnapshot requireOwnedForRead(String callerId, UUID clientId) {
        return snapshots.findById(clientId)
                .filter(snapshot -> snapshot.getOwningAgentId().equals(callerId))
                .filter(snapshot -> !entity.integrated() || snapshot.getClientLifecycle() != ClientLifecycle.DELETED)
                .orElseThrow(() -> {
                    LOG.warn("Client read DENIED: caller={} client={}", callerId, clientId);
                    return new ClientNotFoundException(clientId);
                });
    }
}
