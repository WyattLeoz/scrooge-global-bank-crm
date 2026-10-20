package com.scrooge.crm.usermanagement.domain.promotion;

import com.scrooge.crm.usermanagement.domain.*;

import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PromotionTransitionRepository extends JpaRepository<PromotionTransition, UUID> {

    Optional<PromotionTransition> findFirstByTargetUserIdOrderByCreatedAtDesc(UUID targetUserId);

    Optional<PromotionTransition> findByIdempotencyKey(String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select transition from PromotionTransition transition where transition.id = :id")
    Optional<PromotionTransition> findByIdForUpdate(UUID id);
}
