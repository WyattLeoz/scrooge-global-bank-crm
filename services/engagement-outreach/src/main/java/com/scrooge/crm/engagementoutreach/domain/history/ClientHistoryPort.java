package com.scrooge.crm.engagementoutreach.domain.history;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

/** A client's attempts in one legal entity, newest first, paged. */
public interface ClientHistoryPort {

    Page<AttemptView> attempts(UUID clientId, String legalEntityId, AttemptFilter filter, Pageable page);
}
