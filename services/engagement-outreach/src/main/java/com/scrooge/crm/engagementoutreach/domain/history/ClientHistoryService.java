package com.scrooge.crm.engagementoutreach.domain.history;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** A client's detailed attempts and merged timeline, for their owning agent only. */
@Service
@com.scrooge.crm.engagementoutreach.domain.scope.PublishedOperation
public class ClientHistoryService {

    private final ClientAccessService access;
    private final ClientHistoryQueryPort history;

    public ClientHistoryService(ClientAccessService access, ClientHistoryQueryPort history) {
        this.access = access;
        this.history = history;
    }

    @Transactional(readOnly = true)
    public Page<AttemptView> attempts(String callerId, UUID clientId, AttemptFilter filter, Pageable page) {
        access.requireOwnedForRead(callerId, clientId);
        return history.attempts(clientId, filter, page);
    }

    @Transactional(readOnly = true)
    public Page<TimelineEntry> timeline(String callerId, UUID clientId, Set<TimelineType> types, Pageable page) {
        access.requireOwnedForRead(callerId, clientId);
        return history.timeline(clientId, types, page);
    }
}
