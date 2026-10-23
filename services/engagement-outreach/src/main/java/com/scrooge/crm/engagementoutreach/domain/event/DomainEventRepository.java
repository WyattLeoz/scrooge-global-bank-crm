package com.scrooge.crm.engagementoutreach.domain.event;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DomainEventRepository extends JpaRepository<DomainEvent, UUID> {
}
