package com.scrooge.crm.engagementoutreach.domain.engagement;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EngagementTransitionRepository extends JpaRepository<EngagementTransition, UUID> {
}
