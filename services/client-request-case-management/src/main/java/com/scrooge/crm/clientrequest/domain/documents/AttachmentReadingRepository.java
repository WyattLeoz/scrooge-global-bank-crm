package com.scrooge.crm.clientrequest.domain.documents;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AttachmentReadingRepository extends JpaRepository<AttachmentReading, UUID> {

    List<AttachmentReading> findByAttachmentIdIn(Collection<UUID> attachmentIds);
}
