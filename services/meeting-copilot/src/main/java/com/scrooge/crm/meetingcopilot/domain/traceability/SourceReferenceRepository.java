package com.scrooge.crm.meetingcopilot.domain.traceability;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SourceReferenceRepository extends JpaRepository<SourceReference, UUID> {

    /** Every source behind one document - serves GET .../documents/{documentId}/sources. */
    List<SourceReference> findByDocumentId(UUID documentId);
}
