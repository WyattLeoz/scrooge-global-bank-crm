package com.scrooge.crm.meetingcopilot.domain.context;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ContextItemRepository extends JpaRepository<ContextItem, UUID> {

    List<ContextItem> findBySnapshotIdOrderByOrdinalAsc(UUID snapshotId);
}
