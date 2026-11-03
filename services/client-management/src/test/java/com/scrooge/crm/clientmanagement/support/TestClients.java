package com.scrooge.crm.clientmanagement.support;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.NricProtectionPort.ProtectedNric;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Clients for tests that save straight to the database. Since V39 every live client row needs an NRIC/FIN,
 * so each one gets a placeholder (not a real number) with a unique index hash.
 */
public final class TestClients {

    private TestClients() {
    }

    public static Client create(ClientId clientId, String legalEntityId, String owningAgentId, ClientProfile profile, Instant now) {
        Client client = Client.create(clientId, legalEntityId, owningAgentId, profile, now);
        String hash = HexFormat.of().formatHex(java.nio.ByteBuffer.allocate(32)
            .putLong(client.recordId().getMostSignificantBits()).putLong(client.recordId().getLeastSignificantBits())
            .putLong(System.nanoTime()).putLong(UUID.randomUUID().getLeastSignificantBits()).array());
        client.recordNric(new ProtectedNric(new EncryptedPayload("test-key", new byte[] {1}),
            hash, "567D"));
        return client;
    }
}
