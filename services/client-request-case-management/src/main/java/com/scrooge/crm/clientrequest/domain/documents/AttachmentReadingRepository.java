package com.scrooge.crm.clientrequest.domain.documents;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AttachmentReadingRepository extends JpaRepository<AttachmentReading, UUID> {

    List<AttachmentReading> findByAttachmentIdIn(Collection<UUID> attachmentIds);

    /**
     * Marks readings still waiting since before {@code cutoff} as failed, in one statement, so a result applied at the
     * same moment by another task is never overwritten.
     */
    @Modifying
    @Query("update AttachmentReading r set r.status = :failed, r.detail = :detail, r.readAt = :now "
        + "where r.status = :reading and r.readAt < :cutoff")
    int expireWaiting(@Param("reading") ReadingStatus reading, @Param("failed") ReadingStatus failed, @Param("detail") String detail,
                      @Param("cutoff") Instant cutoff, @Param("now") Instant now);
}
