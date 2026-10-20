package com.scrooge.crm.clientmanagement.domain.client;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VerificationReviewRepository extends JpaRepository<VerificationReview, Long> {
    Optional<VerificationReview> findByLegalEntityIdAndReviewedByAndIdempotencyKey(
        String legalEntityId, String reviewedBy, UUID idempotencyKey);

    Page<VerificationReview> findByLegalEntityIdAndClientIdOrderByReviewedAtDescSequenceDesc(
        String legalEntityId, UUID clientId, Pageable pageable);
}
