package com.scrooge.crm.clientmanagement.domain.client;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationEvidenceReferenceRepository extends JpaRepository<VerificationEvidenceReference, UUID> {
    Optional<VerificationEvidenceReference> findByLegalEntityIdAndReviewMethodAndEvidenceReference(
        String legalEntityId, VerificationReviewCommand.ReviewMethod reviewMethod, String evidenceReference);
}
