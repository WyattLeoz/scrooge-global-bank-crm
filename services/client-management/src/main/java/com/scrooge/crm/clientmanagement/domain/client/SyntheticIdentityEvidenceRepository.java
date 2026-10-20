package com.scrooge.crm.clientmanagement.domain.client;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SyntheticIdentityEvidenceRepository extends JpaRepository<SyntheticIdentityEvidence, Long> {

    Optional<SyntheticIdentityEvidence> findFirstByLegalEntityIdAndClientIdOrderByAttemptIdDesc(
        String legalEntityId, UUID clientId);
}
