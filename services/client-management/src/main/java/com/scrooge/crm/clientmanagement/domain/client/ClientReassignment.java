package com.scrooge.crm.clientmanagement.domain.client;

import java.util.List;
import java.util.UUID;

/** One atomic move from one owner; an empty selection explicitly means all clients. */
public record ClientReassignment(UUID sourceAgentId, UUID targetAgentId, List<UUID> clientIds, boolean allClients) {
    public ClientReassignment {
        if (sourceAgentId == null || targetAgentId == null || sourceAgentId.equals(targetAgentId)) {
            throw new IllegalArgumentException("Choose different source and receiving Agents");
        }
        if (clientIds != null && clientIds.stream().anyMatch(java.util.Objects::isNull)) {
            throw new IllegalArgumentException("Client IDs must not be null");
        }
        clientIds = clientIds == null ? List.of() : clientIds.stream().sorted().toList();
        if (clientIds.size() > 100 || clientIds.stream().distinct().count() != clientIds.size()
                || (allClients ? !clientIds.isEmpty() : clientIds.isEmpty())) {
            throw new IllegalArgumentException("Choose up to 100 distinct clients or explicitly transfer all clients");
        }
    }
}
