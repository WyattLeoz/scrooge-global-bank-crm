package com.scrooge.crm.engagementoutreach.domain.attempt;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AttemptLogResponseRepository extends JpaRepository<AttemptLogResponse, UUID> {
}
