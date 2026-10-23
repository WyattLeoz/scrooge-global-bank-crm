package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessPort;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshotRepository;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Demo mode's write-ownership check: the seeded snapshot's owning agent, in place of Client
 * Management. The repository is looked up on first use, so contexts without JPA still start.
 */
public final class SnapshotClientAccessAdapter implements ClientAccessPort {

    private final Supplier<ClientProfileSnapshotRepository> snapshots;

    public SnapshotClientAccessAdapter(Supplier<ClientProfileSnapshotRepository> snapshots) {
        this.snapshots = snapshots;
    }

    @Override
    public boolean mayRecordOutreach(String callerId, UUID clientId) {
        return snapshots.get().findById(clientId).map(s -> s.getOwningAgentId().equals(callerId)).orElse(false);
    }
}
