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
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeFinalisationService;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The short transactions around one identity-provider call: recover, claim and settle.
 *
 * <p>A separate bean from {@link IdentityCommandDispatchService}, so each method gets its own
 * transactional proxy - called from the orchestrator they would be self-invocations and
 * {@code @Transactional} would silently not apply.
 *
 * <p><b>No transaction spans a provider call.</b> Ownership of a claimed row is carried by its
 * committed {@code claimed_by} token, and every settlement re-locks the row and checks that token
 * before changing anything, so a slow dispatcher cannot settle a command a sibling has since
 * recovered.
 *
 * <p>{@code last_error} only ever receives the fixed codes below or a code from an
 * {@link IdentityCommandResult}, never exception or provider text.
 */
@Service
public class IdentityCommandClaimService {

    static final String STALE_CLAIM = "DISPATCHER_CLAIM_EXPIRED";
    static final String DISPATCH_ERROR = "DISPATCH_ERROR";
    static final String SUBJECT_MISMATCH = "SUBJECT_MISMATCH";
    static final String SUBJECT_NOT_RETURNED = "SUBJECT_NOT_RETURNED";
    static final String SUPERSEDED_BY_CRM_STATE = "SUPERSEDED_BY_CRM_STATE";
    static final String USER_DELETED_BEFORE_BINDING = "USER_DELETED_BEFORE_BINDING";

    private final IdentityCommandOutboxRepository outbox;
    private final CrmUserRepository users;
    private final IdentityCommandPolicy policy;
    private final EmailChangeFinalisationService emailChanges;
    private final Clock clock;
    private final SessionLifecycleService sessions;

    public IdentityCommandClaimService(
            IdentityCommandOutboxRepository outbox, CrmUserRepository users, IdentityCommandPolicy policy,
            EmailChangeFinalisationService emailChanges, SessionLifecycleService sessions, Clock clock) {
        this.outbox = outbox;
        this.users = users;
        this.policy = policy;
        this.emailChanges = emailChanges;
        this.clock = clock;
        this.sessions = sessions;
    }

    /**
     * Returns claims left behind by a dispatcher presumed dead to PENDING, with backoff.
     *
     * <p>Not a re-claim: the dead dispatcher's attempt was already counted. The provider call it
     * was making may have succeeded, which is safe - every port command converges on a replay.
     */
    @Transactional
    public Map<UUID, IdentityCommandSettlement> recoverStaleClaims() {
        Instant now = now();
        Map<UUID, IdentityCommandSettlement> recovered = new LinkedHashMap<>();
        for (IdentityCommandOutbox stale : outbox.lockStaleClaims(policy.staleClaimCutoff(now), policy.batchSize())) {
            stale.retryLater(policy, STALE_CLAIM, now);
            recovered.put(stale.id(), IdentityCommandSettlement.RETRY_SCHEDULED);
        }
        return recovered;
    }

    /** Takes ownership of one batch. The claim commits on return, releasing the row locks before any provider call. */
    @Transactional
    public List<IdentityCommandOutbox> claimBatch(String claimToken) {
        Instant now = now();
        List<IdentityCommandOutbox> batch = outbox.lockDispatchableBatch(now, policy.batchSize());
        for (IdentityCommandOutbox command : batch) {
            command.claim(claimToken, now);
        }
        return batch;
    }

    /** Applies what the provider reported, if this batch still owns the claim. */
    @Transactional
    public IdentityCommandSettlement settle(UUID commandId, String claimToken, IdentityCommandResult result) {
        Objects.requireNonNull(result, "result must not be null");
        Optional<IdentityCommandOutbox> owned = ownedClaim(commandId, claimToken);
        if (owned.isEmpty()) {
            return IdentityCommandSettlement.SKIPPED;
        }
        IdentityCommandOutbox command = owned.get();
        Instant now = now();
        return switch (result.outcome()) {
            case SUCCEEDED -> switch (command.commandType()) {
                case CREATE_USER -> settleProvisioning(command, result.subject(), now);
                case RESET_PASSWORD -> {
                    CrmUser user = users.findAllByIdForUpdate(List.of(command.userId())).stream()
                            .findFirst()
                            .orElseThrow(() -> new IllegalStateException("identity command references no user: " + command.id()));
                    // Cognito has accepted the reset. Revoke CRM access now, rather than waiting
                    // for the recipient to choose a password; old JWTs may otherwise remain valid.
                    sessions.terminateAllForUser(user, SessionTerminationReason.PASSWORD_RESET_REQUESTED);
                    yield complete(command, now);
                }
                case ACTIVATE_EMAIL -> emailChanges.succeed(command.userId())
                        ? complete(command, now)
                        : supersede(command, SUPERSEDED_BY_CRM_STATE, now);
                default -> complete(command, now);
            };
            case TRANSIENT -> retry(command, result.code(), now);
            case PROFILE_MISSING, REJECTED -> {
                if (command.commandType() == IdentityCommandType.ACTIVATE_EMAIL) {
                    if (!emailChanges.fail(command.userId(), result.code())) {
                        yield supersede(command, SUPERSEDED_BY_CRM_STATE, now);
                    }
                }
                command.fail(result.code(), now);
                yield IdentityCommandSettlement.FAILED;
            }
        };
    }

    /** Completes a command the user's current CRM state no longer calls for, without a provider call. */
    @Transactional
    public IdentityCommandSettlement supersede(UUID commandId, String claimToken, String code) {
        Instant now = now();
        return ownedClaim(commandId, claimToken)
                .map(command -> {
                    command.supersede(code, now);
                    return IdentityCommandSettlement.SUPERSEDED;
                })
                .orElse(IdentityCommandSettlement.SKIPPED);
    }

    /**
     * Settles a provider call that threw or answered nothing - an adapter defect - as a transient
     * failure, so the row cannot sit claimed until the claim timeout.
     */
    @Transactional
    public IdentityCommandSettlement settleAfterError(UUID commandId, String claimToken) {
        Instant now = now();
        return ownedClaim(commandId, claimToken)
                .map(command -> retry(command, DISPATCH_ERROR, now))
                .orElse(IdentityCommandSettlement.SKIPPED);
    }

    /**
     * Binds the provider's subject to the user in the same transaction that completes provisioning,
     * so a completed {@code CREATE_USER} always leaves the mapping recorded.
     *
     * <p>A user deleted while provisioning was in flight is completed without binding: deletion is
     * terminal, and the {@code DISABLE_USER} command deletion enqueued follows this one for the
     * same user, addressing the profile by its stable username rather than its subject.
     */
    private IdentityCommandSettlement settleProvisioning(IdentityCommandOutbox command, String subject, Instant now) {
        if (subject == null) {
            // An adapter defect. Retrying converges: a replayed create reconciles to the existing profile.
            return retry(command, SUBJECT_NOT_RETURNED, now);
        }
        CrmUser user = users.findAllByIdForUpdate(List.of(command.userId())).stream()
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("identity command references no user: " + command.id()));
        if (user.status().isTerminal()) {
            command.supersede(USER_DELETED_BEFORE_BINDING, now);
            return IdentityCommandSettlement.SUPERSEDED;
        }
        if (user.cognitoSub() != null && !user.cognitoSub().equals(subject)) {
            command.fail(SUBJECT_MISMATCH, now);
            return IdentityCommandSettlement.FAILED;
        }
        user.bindIdentitySubject(subject, now);
        return complete(command, now);
    }

    private static IdentityCommandSettlement complete(IdentityCommandOutbox command, Instant now) {
        command.complete(now);
        return IdentityCommandSettlement.COMPLETED;
    }

    private static IdentityCommandSettlement supersede(IdentityCommandOutbox command, String code, Instant now) {
        command.supersede(code, now);
        return IdentityCommandSettlement.SUPERSEDED;
    }


    private IdentityCommandSettlement retry(IdentityCommandOutbox command, String code, Instant now) {
        command.retryLater(policy, code, now);
        return IdentityCommandSettlement.RETRY_SCHEDULED;
    }

    private Optional<IdentityCommandOutbox> ownedClaim(UUID commandId, String claimToken) {
        return outbox.findByIdForUpdate(commandId)
                .filter(command -> command.status() == IdentityCommandStatus.CLAIMED
                        && claimToken.equals(command.claimedBy()));
    }

    /** Microseconds, matching TIMESTAMPTZ, so a claim time compared against a cutoff in SQL is the instant recorded. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
