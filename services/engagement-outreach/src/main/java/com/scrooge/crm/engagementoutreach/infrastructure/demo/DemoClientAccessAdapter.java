package com.scrooge.crm.engagementoutreach.infrastructure.demo;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessPort;
import com.scrooge.crm.engagementoutreach.domain.access.ClientAction;
import java.util.Map;
import java.util.UUID;

/**
 * Demo mode's stand-in for Client Management's access decision: the owner each seeded client
 * names in {@code seed/outreach-demo.json}. The owner may record and read; anyone else, and any
 * client not in the seed, is refused.
 */
public final class DemoClientAccessAdapter implements ClientAccessPort {

    private final Map<UUID, String> owners;

    public DemoClientAccessAdapter(Map<UUID, String> owners) {
        this.owners = Map.copyOf(owners);
    }

    /** The owners listed in the committed demo seed. */
    public static DemoClientAccessAdapter fromSeed() {
        return new DemoClientAccessAdapter(SeedFixture.read().owners());
    }

    @Override
    public boolean allows(String callerId, UUID clientId, ClientAction action) {
        return callerId.equals(owners.get(clientId));
    }
}
