package com.scrooge.crm.clientmanagement.domain;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface ClientRepository extends JpaRepository<Client, UUID>, JpaSpecificationExecutor<Client> {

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

    Optional<Client> findByClientId(UUID clientId);

    boolean existsByLegalEntityIdAndEmailNormalized(String legalEntityId, String emailNormalized);

    boolean existsByLegalEntityIdAndPhoneCanonical(String legalEntityId, String phoneCanonical);
}

