package com.scrooge.crm.engagementoutreach.domain.history;

import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** Read-only history for the client page. Newest first, paged. */
public interface ClientHistoryQueryPort {

    Page<AttemptView> attempts(UUID clientId, AttemptFilter filter, Pageable page);

    /** One attempt, numbered within its campaign like the list. */
    AttemptView attempt(UUID clientId, UUID attemptId);

    Page<TimelineEntry> timeline(UUID clientId, Set<TimelineType> types, Pageable page);
}
