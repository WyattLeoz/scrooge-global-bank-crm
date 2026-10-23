package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContactAttemptRepository extends JpaRepository<ContactAttempt, UUID> {

    /** Campaign attempts with no priority recorded yet: seeded history waiting for its replay. */
    List<ContactAttempt> findByCampaignIdIsNotNullAndPriorityScoreAtContactIsNullOrderByOccurredAt();

    /** The idempotency lookup (uq_attempt_idempotency). */
    Optional<ContactAttempt> findByRecordedByAndIdempotencyKey(String recordedBy, String idempotencyKey);

    /** For the per-agent rate limit (ix_attempt_recorder). */
    @org.springframework.data.jpa.repository.Query("select count(a) from ContactAttempt a, ClientProfileSnapshot s where s.clientId=a.clientId and s.legalEntityId=:#{@outreachEntity.entity()} and (a.campaignId is null or exists (select c from Campaign c where c.campaignId=a.campaignId and c.legalEntityId=:#{@outreachEntity.entity()})) and a.recordedBy=:recordedBy and a.recordedAt>:since")
    long countByRecordedByAndRecordedAtAfter(String recordedBy, Instant since);
}
