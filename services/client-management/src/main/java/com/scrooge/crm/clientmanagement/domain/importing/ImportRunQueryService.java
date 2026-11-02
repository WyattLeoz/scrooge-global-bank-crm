package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets Admins see how transaction imports went: each run's counts and status, why it stopped early,
 * and the records it rejected. Runs and rejections are operational records kept 30 days; they hold
 * no client details, so reading them is not a client read and is not audited.
 */
@Service
public class ImportRunQueryService {

    private final ImportRunRepository runs;
    private final ImportRejectionRepository rejections;
    private final ClientOperationAuthorizationService authorization;

    public ImportRunQueryService(ImportRunRepository runs, ImportRejectionRepository rejections,
        ClientOperationAuthorizationService authorization) {
        this.runs = runs;
        this.rejections = rejections;
        this.authorization = authorization;
    }

    @Transactional(readOnly = true)
    public Page<ImportRun> list(Actor actor, Pageable pageable, String correlationId) {
        Actor admin = requireAdmin(actor, correlationId);
        return runs.findByLegalEntityIdOrderByStartedAtDesc(admin.legalEntityId(), pageable);
    }

    @Transactional(readOnly = true)
    public ImportRun get(UUID runId, Actor actor, String correlationId) {
        Actor admin = requireAdmin(actor, correlationId);
        return runs.findByRunIdAndLegalEntityId(runId, admin.legalEntityId())
            .orElseThrow(DomainException::importRunNotFound);
    }

    @Transactional(readOnly = true)
    public Page<ImportRejection> rejections(UUID runId, Actor actor, Pageable pageable, String correlationId) {
        ImportRun run = get(runId, actor, correlationId);
        return rejections.findByRunIdOrderByOccurredAtAscRejectionIdAsc(run.runId(), pageable);
    }

    private Actor requireAdmin(Actor actor, String correlationId) {
        if (actor == null) {
            throw new IllegalArgumentException("actor is required");
        }
        Actor current = authorization.reauthorizeRead(actor, actor.legalEntityId(), correlationId);
        if (!current.isAdministrator()) {
            throw new ClientForbiddenException();
        }
        return current;
    }
}
