package com.scrooge.crm.usermanagement.domain.onboarding;

import com.scrooge.crm.usermanagement.domain.Problem;
import com.scrooge.crm.usermanagement.domain.ProblemException;
import com.scrooge.crm.usermanagement.domain.*;
import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;

import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The short transaction that turns a verified pending user active.
 *
 * <p>Called by {@link OnboardingService} only after the provider state was read with no transaction
 * open. The user row is locked, so concurrent completions serialise: the first activates and audits,
 * every later one finds the user no longer pending and changes nothing. {@link CrmUser#activate}
 * refuses a subject other than the bound one.
 */
@Service
public class OnboardingActivationService {

    private final CrmUserRepository users;
    private final AuditAppendService audit;
    private final Clock clock;

    public OnboardingActivationService(CrmUserRepository users, AuditAppendService audit, Clock clock) {
        this.users = users;
        this.audit = audit;
        this.clock = clock;
    }

    /** @return the activated user, or empty if it was no longer pending once locked */
    @Transactional
    public Optional<CrmUser> activate(UUID userId, SessionIdentity token, String requestKey, CorrelationId correlationId) {
        CrmUser user = users.findAllByIdForUpdate(List.of(userId)).stream()
                .findFirst()
                .orElseThrow(() -> new ProblemException(Problem.USER_NOT_FOUND, userId));
        if (user.status() != AccountStatus.PENDING) {
            return Optional.empty();
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        user.activate(token.subject(), now);
        audit.append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_ONBOARDING_COMPLETED, requestKey),
                AuditAction.USER_ONBOARDING_COMPLETED,
                AuditOutcome.SUCCEEDED,
                user.id(),
                user.id(),
                correlationId,
                AuditPayload.of(AuditChangeSet.of(
                        new AuditChange(AuditField.ACCOUNT_STATUS, AccountStatus.PENDING.name(), AccountStatus.ACTIVE.name()),
                        AuditChange.set(AuditField.ONBOARDING_COMPLETED_AT, now.toString()))));
        return Optional.of(user);
    }
}
