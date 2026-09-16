package com.scrooge.crm.usermanagement.domain;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;

public interface PromotionTransitionRepository extends JpaRepository<PromotionTransition, UUID> {

    Optional<PromotionTransition> findByIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select transition from PromotionTransition transition where transition.id = :id")
    Optional<PromotionTransition> findByIdForUpdate(UUID id);
}
