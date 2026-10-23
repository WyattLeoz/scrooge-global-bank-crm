package com.scrooge.crm.usermanagement.domain.credential;

import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.Role;

import com.scrooge.crm.usermanagement.domain.identity.IdentityProviderPort;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Non-enumerating self-service Forgot Password initiation. */
@Service
public class PasswordResetService {
    private final CrmUserRepository users;
    private final IdentityProviderPort provider;
    private final AuditAppendService audit;

    public PasswordResetService(CrmUserRepository users, IdentityProviderPort provider, AuditAppendService audit) {
        this.users = users;
        this.provider = provider;
        this.audit = audit;
    }

    /** Always returns normally: callers receive the same accepted response for every email. */
    @Transactional
    public void request(String email, CorrelationId correlationId) {
        String normalized = CrmUser.normalizeEmail(Objects.requireNonNull(email, "email"));
        users.findByEmailNormalized(normalized)
                .filter(this::eligibleForSelfServiceReset)
                .ifPresent(user -> requestForKnownEligibleUser(user, correlationId));
    }

    private boolean eligibleForSelfServiceReset(CrmUser user) {
        return (user.status() == AccountStatus.ACTIVE || user.status() == AccountStatus.DISABLED)
                && user.role() != Role.ROOT_ADMIN && user.credentialTransitionId() == null;
    }

    private void requestForKnownEligibleUser(CrmUser user, CorrelationId correlationId) {
        // Provider failures intentionally remain indistinguishable at the public boundary.
        provider.requestPasswordReset(user.id());
        audit.append(AuditIdempotencyKey.forRequest(AuditAction.PASSWORD_RESET_REQUESTED,
                        "self-service:" + user.id() + ":" + correlationId.value()),
                AuditAction.PASSWORD_RESET_REQUESTED, AuditOutcome.SUCCEEDED, user.id(), user.id(), correlationId,
                AuditPayload.empty());
    }
}
