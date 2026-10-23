package com.scrooge.crm.engagementoutreach.domain.client;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientClosureRepository extends JpaRepository<ClientClosure, UUID> {

    /** A client has at most one open closure (uq_closure_open). */
    Optional<ClientClosure> findByClientIdAndReopenedAtIsNull(UUID clientId);
}
