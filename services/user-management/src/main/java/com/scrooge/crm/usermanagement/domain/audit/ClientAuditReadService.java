package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.bootstrap.CallingService;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

/** Client Management-only read over its own events in the current legal entity. */
@Service
public class ClientAuditReadService {

    private final AuditReadPort audit;
    private final AuditOwnerPolicy owner;

    public ClientAuditReadService(AuditReadPort audit, AuditOwnerPolicy owner) {
        this.audit = audit;
        this.owner = owner;
    }

    public Page<AuditReadRecord> list(CallingService caller, UUID clientId, int page, int size) {
        if (caller != CallingService.CLIENT_SERVICE) {
            throw new ProblemException(Problem.FORBIDDEN);
        }
        return audit.listClient(clientId, owner.legalEntityId(), PageRequest.of(page, size));
    }
}
