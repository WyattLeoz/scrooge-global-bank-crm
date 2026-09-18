package com.scrooge.crm.clientmanagement.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClientRepository extends JpaRepository<Client, UUID> {

    Optional<Client> findByLegalEntityIdAndClientIdAndLifecycleNot(
        String legalEntityId,
        UUID clientId,
        ClientLifecycle lifecycle
    );

    Optional<Client> findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
        String legalEntityId,
        String owningAgentId,
        UUID clientId,
        ClientLifecycle lifecycle
    );

    boolean existsByLegalEntityIdAndEmailNormalized(String legalEntityId, String emailNormalized);

    boolean existsByLegalEntityIdAndPhoneCanonical(String legalEntityId, String phoneCanonical);
}

