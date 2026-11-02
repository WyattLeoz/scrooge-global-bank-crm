package com.scrooge.crm.engagementoutreach.domain.client;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

/** Closures in one legal entity; a row without one counts as the configured entity. */
public interface ClientClosureRepository extends JpaRepository<ClientClosure, UUID> {

    @Query("""
            select cl from ClientClosure cl
            where cl.clientId = :clientId and cl.reopenedAt is null and coalesce(cl.legalEntityId, :entity) = :entity""")
    List<ClientClosure> findOpenForClient(UUID clientId, String entity);

    /** A client has at most one open closure (uq_closure_open). */
    default Optional<ClientClosure> findOpen(UUID clientId, String entity) {
        return findOpenForClient(clientId, entity).stream().findFirst();
    }
}
