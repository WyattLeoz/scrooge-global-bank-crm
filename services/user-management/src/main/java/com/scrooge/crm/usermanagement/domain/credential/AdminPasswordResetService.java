package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;

import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandService;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Enqueues an authorised administrator reset; the target alone chooses the replacement password. */
@Service
public class AdminPasswordResetService {
    private final MutationAuthorizationService authorization;
    private final IdentityCommandService commands;
    private final AuditAppendService audit;

    public AdminPasswordResetService(MutationAuthorizationService authorization, IdentityCommandService commands,
            AuditAppendService audit) {
        this.authorization = authorization;
        this.commands = commands;
        this.audit = audit;
    }

    @Transactional
    public IdentityCommandOutbox initiate(Actor actor, UUID userId, String idempotencyKey, CorrelationId correlationId) {
        AuthorizedTarget target = authorization.authorize(actor, UserOperation.INITIATE_PASSWORD_RESET, userId);
        if (target.target().status() != AccountStatus.ACTIVE && target.target().status() != AccountStatus.DISABLED) {
            throw new ProblemException(Problem.USER_STATUS_CONFLICT, userId);
        }
        IdentityCommandOutbox command = commands.enqueue(userId, IdentityCommandType.RESET_PASSWORD,
                IdentityCommandKey.forRequest(IdentityCommandType.RESET_PASSWORD, userId, idempotencyKey));
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.PASSWORD_RESET_REQUESTED, idempotencyKey),
                AuditAction.PASSWORD_RESET_REQUESTED, AuditOutcome.SUCCEEDED, target.actor().id(), userId,
                correlationId, AuditPayload.empty());
        return command;
    }
}
