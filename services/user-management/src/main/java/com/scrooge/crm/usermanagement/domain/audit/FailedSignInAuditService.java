package com.scrooge.crm.usermanagement.domain.audit;

import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Audits failed sign-ins that Cognito itself evaluated, as {@link AuditAction#LOGIN_FAILED}.
 *
 * <p>The only source is Cognito's user-activity log, forwarded through the sign-in-events queue.
 * Nothing a browser reports reaches this, so a failed-sign-in record cannot be forged by a client.
 * The record is dated at Cognito's evaluation, its actor and subject are both the account the
 * attempt was against, and its key {@code login-failed:<eventId>} makes a redelivered message
 * converge on the first record.
 */
@Service
public class FailedSignInAuditService {

    /** What became of one failed sign-in. Either way the message is finished with. */
    public enum Result {
        RECORDED,
        /** No CRM user has this username, so there is nobody to record it against. */
        UNKNOWN_USER
    }

    private final CrmUserRepository users;
    private final AuditAppendService audit;

    public FailedSignInAuditService(CrmUserRepository users, AuditAppendService audit) {
        this.users = users;
        this.audit = audit;
    }

    /**
     * @throws IllegalArgumentException if the event ID cannot form an idempotency key
     */
    @Transactional
    public Result record(FailedSignIn signIn) {
        AuditIdempotencyKey key = AuditIdempotencyKey.forSignInEvent(signIn.eventId());
        Optional<CrmUser> user = userId(signIn.userName()).flatMap(users::findById);
        if (user.isEmpty()) {
            return Result.UNKNOWN_USER;
        }
        UUID userId = user.get().id();
        audit.appendOccurredAt(
                key,
                AuditAction.LOGIN_FAILED,
                AuditOutcome.FAILED,
                userId,
                userId,
                signIn.occurredAt(),
                CorrelationId.fresh(),
                reasonCode(signIn),
                AuditPayload.empty());
        return Result.RECORDED;
    }

    /**
     * A wrong password first, then a wrong TOTP code, then a risk block; anything else Cognito
     * called a failure is {@code SIGN_IN_FAILED}.
     */
    static String reasonCode(FailedSignIn signIn) {
        if (signIn.challenges().stream().anyMatch(c -> c.isPassword() && c.failed())) {
            return "PASSWORD_INCORRECT";
        }
        if (signIn.challenges().stream().anyMatch(c -> c.isMfa() && c.failed())) {
            return "MFA_CODE_INCORRECT";
        }
        if ("BLOCK".equalsIgnoreCase(signIn.riskDecision())) {
            return "BLOCKED_BY_RISK";
        }
        return "SIGN_IN_FAILED";
    }

    private static Optional<UUID> userId(String userName) {
        try {
            return Optional.of(UUID.fromString(userName));
        } catch (IllegalArgumentException notACrmUser) {
            return Optional.empty();
        }
    }
}
