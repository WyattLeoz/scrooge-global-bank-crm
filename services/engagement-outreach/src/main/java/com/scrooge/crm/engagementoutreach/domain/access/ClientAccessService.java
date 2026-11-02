package com.scrooge.crm.engagementoutreach.domain.access;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Client access for one request. Outreach keeps no copy of who owns a client: Client Management
 * decides. Call it before opening a database transaction, so no connection is held while waiting.
 */
@Service
public class ClientAccessService {

    private static final Logger LOG = LoggerFactory.getLogger(ClientAccessService.class);

    private final ClientAccessPort access;

    public ClientAccessService(ClientAccessPort access) {
        this.access = access;
    }

    /**
     * A refusal looks the same as a missing client (404); an unavailable decision is a 503 and
     * nothing is read or written.
     */
    public void require(String callerId, UUID clientId, ClientAction action) {
        if (!access.allows(callerId, clientId, action)) {
            LOG.warn("Client access DENIED: caller={} client={} action={}", callerId, clientId, action);
            throw new ClientNotFoundException(clientId);
        }
    }
}
