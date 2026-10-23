package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;

import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Authorizes read-only administrator access to final audit records. */
@Service
@Transactional(readOnly = true)
public class AuditReadService {
    private static final Sort ORDER = Sort.by(Sort.Direction.DESC, "occurredAt").and(Sort.by(Sort.Direction.DESC, "id"));
    private final AuditReadPort audit;
    private final UserPermissionPolicy permissions;
    public AuditReadService(AuditReadPort audit, UserPermissionPolicy permissions) { this.audit = audit; this.permissions = permissions; }
    public Page<AuditReadRecord> list(Actor actor, int page, int size) { authorize(actor); return audit.list(PageRequest.of(page, size, ORDER)); }
    public AuditReadRecord get(Actor actor, UUID id) { authorize(actor); return audit.findById(id).orElseThrow(() -> new ProblemException(Problem.AUDIT_EVENT_NOT_FOUND, id)); }
    private void authorize(Actor actor) { if (!permissions.permits(actor.role(), UserOperation.VIEW_AUDIT_EVENTS)) throw new ProblemException(Problem.FORBIDDEN, UserOperation.VIEW_AUDIT_EVENTS); }
}
