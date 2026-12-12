package com.scrooge.crm.meetingcopilot.domain.connector;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ConnectorCredentialRepository extends JpaRepository<ConnectorCredential, UUID> {

    /** The one live credential for an Agent and provider; every lookup is scoped to the Agent, never by id alone. */
    Optional<ConnectorCredential> findByAgentIdAndProviderAndDisconnectedAtIsNull(UUID agentId, ConnectorProvider provider);

    List<ConnectorCredential> findByAgentIdAndDisconnectedAtIsNull(UUID agentId);

    /**
     * Holds a transaction-scoped PostgreSQL advisory lock on one Agent-and-provider slot, released at commit.
     * Two handshakes finishing together for the same slot would otherwise both see "no credential yet" and
     * both insert, and the unique index would turn the loser into an error; serialised, the second finds the
     * first's row and reconnects it instead. Must be called inside a transaction.
     */
    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtextextended(:slot, 0))) locked", nativeQuery = true)
    int lockSlot(@Param("slot") String slot);
}
