package com.scrooge.crm.usermanagement.domain.identity;

import com.scrooge.crm.usermanagement.domain.user.AccountStatus;
import com.scrooge.crm.usermanagement.domain.user.CredentialTransitionType;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservation;
import com.scrooge.crm.usermanagement.domain.user.CrmEmailReservationRepository;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.CrmUserRepository;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;

import com.scrooge.crm.usermanagement.domain.*;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One identity-provider change waiting to follow a committed local change.
 *
 * <p>Inserted in the same transaction as the business change it follows, so that change cannot
 * commit without it, and applied later by a dispatcher with no transaction open. It carries only
 * the user, the command type and its place in that user's commit order: the dispatcher reads
 * current inputs such as the email from {@code crm_user} at dispatch time, so no copy of personal
 * data - and never a credential - sits in this table.
 *
 * <p>{@link #userSequence()} is what orders a user's commands at the provider, not
 * {@code createdAt}: a creation time is read before its transaction commits, so it can disagree
 * with commit order, and commands enqueued in one transaction share it.
 *
 * <p>The state machine is:
 * <pre>
 *   PENDING --claim--> CLAIMED --complete-----> COMPLETED
 *                         |------supersede----> COMPLETED (last_error names why nothing was sent)
 *                         |------retryLater---> PENDING   (backoff; never exhausts)
 *                         '------fail---------> FAILED    (terminal, retained for an operator)
 * </pre>
 */
@Entity
@Table(name = "identity_command_outbox")
public class IdentityCommandOutbox {

    /** Matches the {@code last_error} column. Codes are fixed strings well inside it. */
    public static final int MAX_LAST_ERROR_LENGTH = 100;

    /** Matches the {@code claimed_by} column. */
    public static final int MAX_CLAIMED_BY_LENGTH = 64;

    @Id
    @Column(nullable = false, updatable = false)
    private UUID id;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    /** This command's place in its user's commit order; see {@link CrmUser#allocateIdentityCommandSequence()}. */
    @Column(name = "user_sequence", nullable = false, updatable = false)
    private long userSequence;

    @Enumerated(EnumType.STRING)
    @Column(name = "command_type", nullable = false, updatable = false, length = 50)
    private IdentityCommandType commandType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private IdentityCommandStatus status;

    @Column(name = "attempt_count", nullable = false)
    private int attemptCount;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /** Null until the command completes, whether applied or superseded. */
    @Column(name = "completed_at")
    private Instant completedAt;

    /** Null unless a dispatcher currently holds this row. */
    @Column(name = "claimed_at")
    private Instant claimedAt;

    /** An operational dispatcher/batch token. Never a user, session or token value. */
    @Column(name = "claimed_by", length = MAX_CLAIMED_BY_LENGTH)
    private String claimedBy;

    /** A fixed failure or supersession code. Never a provider message or personal data. */
    @Column(name = "last_error", length = MAX_LAST_ERROR_LENGTH)
    private String lastError;

    /** Null unless the command ended in a terminal failure. */
    @Column(name = "failed_at")
    private Instant failedAt;

    /** For JPA only. */
    protected IdentityCommandOutbox() {
    }

    /**
     * The only way to create a row: dispatchable the moment its transaction commits.
     *
     * @param userSequence the place allocated under the user row lock; at least 1
     */
    public static IdentityCommandOutbox pending(
            UUID userId, IdentityCommandType commandType, IdentityCommandKey key, long userSequence, Instant now) {
        if (userSequence < 1) {
            throw new IllegalArgumentException("userSequence must be at least 1");
        }
        IdentityCommandOutbox command = new IdentityCommandOutbox();
        command.id = UUID.randomUUID();
        command.userId = Objects.requireNonNull(userId, "userId must not be null");
        command.commandType = Objects.requireNonNull(commandType, "commandType must not be null");
        command.idempotencyKey = Objects.requireNonNull(key, "key must not be null").value();
        command.userSequence = userSequence;
        command.status = IdentityCommandStatus.PENDING;
        command.attemptCount = 0;
        command.createdAt = Objects.requireNonNull(now, "now must not be null");
        command.nextAttemptAt = now;
        return command;
    }

    /**
     * Takes ownership for one attempt. The attempt is counted here, so a dispatcher that dies
     * mid-call has still spent it. A stale claim is recovered through {@link #retryLater}, never
     * by claiming a CLAIMED row again.
     */
    public void claim(String claimToken, Instant now) {
        if (claimToken == null || claimToken.isBlank()) {
            throw new IllegalArgumentException("claimToken must not be blank");
        }
        if (claimToken.length() > MAX_CLAIMED_BY_LENGTH) {
            throw new IllegalArgumentException("claimToken must not exceed " + MAX_CLAIMED_BY_LENGTH);
        }
        if (status != IdentityCommandStatus.PENDING) {
            throw new IllegalStateException("cannot claim an identity command in status " + status);
        }
        status = IdentityCommandStatus.CLAIMED;
        claimedAt = Objects.requireNonNull(now, "now must not be null");
        claimedBy = claimToken;
        attemptCount++;
    }

    /** The provider confirmed the change. */
    public void complete(Instant now) {
        requireClaimed("complete");
        status = IdentityCommandStatus.COMPLETED;
        completedAt = Objects.requireNonNull(now, "now must not be null");
        lastError = null;
        releaseClaim();
    }

    /**
     * The command no longer applies to the user's current CRM state - a resend for a user who
     * already onboarded, an enable for a user deleted since - so nothing was sent.
     */
    public void supersede(String code, Instant now) {
        requireClaimed("supersede");
        status = IdentityCommandStatus.COMPLETED;
        completedAt = Objects.requireNonNull(now, "now must not be null");
        lastError = truncate(code);
        releaseClaim();
    }

    /** A transient failure: back to PENDING with backoff. Never moves to FAILED. */
    public void retryLater(IdentityCommandPolicy policy, String code, Instant now) {
        Objects.requireNonNull(policy, "policy must not be null");
        requireClaimed("retry");
        status = IdentityCommandStatus.PENDING;
        nextAttemptAt = policy.nextAttemptAt(attemptCount, now);
        lastError = truncate(code);
        releaseClaim();
    }

    /** A terminal provider answer. Retained, never retried and never discarded. */
    public void fail(String code, Instant now) {
        requireClaimed("fail");
        status = IdentityCommandStatus.FAILED;
        failedAt = Objects.requireNonNull(now, "now must not be null");
        lastError = truncate(code);
        releaseClaim();
    }

    private void requireClaimed(String action) {
        if (status != IdentityCommandStatus.CLAIMED) {
            throw new IllegalStateException("cannot " + action + " an identity command in status " + status);
        }
    }

    private void releaseClaim() {
        claimedAt = null;
        claimedBy = null;
    }

    private static String truncate(String code) {
        if (code == null || code.isBlank()) {
            return null;
        }
        return code.length() <= MAX_LAST_ERROR_LENGTH ? code : code.substring(0, MAX_LAST_ERROR_LENGTH);
    }

    public UUID id() {
        return id;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public UUID userId() {
        return userId;
    }

    public long userSequence() {
        return userSequence;
    }

    public IdentityCommandType commandType() {
        return commandType;
    }

    public IdentityCommandStatus status() {
        return status;
    }

    public int attemptCount() {
        return attemptCount;
    }

    public Instant nextAttemptAt() {
        return nextAttemptAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant completedAt() {
        return completedAt;
    }

    public Instant claimedAt() {
        return claimedAt;
    }

    public String claimedBy() {
        return claimedBy;
    }

    public String lastError() {
        return lastError;
    }

    public Instant failedAt() {
        return failedAt;
    }
}
