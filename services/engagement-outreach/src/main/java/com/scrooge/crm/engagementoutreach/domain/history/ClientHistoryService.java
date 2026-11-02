package com.scrooge.crm.engagementoutreach.domain.history;

import com.scrooge.crm.engagementoutreach.domain.access.ClientAccessService;
import com.scrooge.crm.engagementoutreach.domain.access.ClientAction;
import com.scrooge.crm.engagementoutreach.domain.scope.OutreachEntity;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/** A client's attempt history, for whoever Client Management lets read it. */
@Service
public class ClientHistoryService {

    private final ClientAccessService access;
    private final ClientHistoryPort history;
    private final OutreachEntity entity;

    public ClientHistoryService(ClientAccessService access, ClientHistoryPort history, OutreachEntity entity) {
        this.access = access;
        this.history = history;
        this.entity = entity;
    }

    public Page<AttemptView> attempts(String callerId, UUID clientId, AttemptFilter filter, Pageable page) {
        access.require(callerId, clientId, ClientAction.READ_OUTREACH_HISTORY);
        return history.attempts(clientId, entity.entity(), filter, page);
    }
}
