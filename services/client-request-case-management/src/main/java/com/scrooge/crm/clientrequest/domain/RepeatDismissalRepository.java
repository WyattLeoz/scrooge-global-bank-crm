package com.scrooge.crm.clientrequest.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RepeatDismissalRepository extends JpaRepository<RepeatDismissal, UUID> {

    List<RepeatDismissal> findByCaseId(UUID caseId);

    boolean existsByCaseIdAndOtherCaseId(UUID caseId, UUID otherCaseId);
}
