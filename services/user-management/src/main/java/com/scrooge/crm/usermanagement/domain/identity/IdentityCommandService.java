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

import com.scrooge.crm.usermanagement.domain.audit.AuditAction;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendConflictException;
import com.scrooge.crm.usermanagement.domain.audit.AuditAppendService;
import com.scrooge.crm.usermanagement.domain.audit.AuditChange;
import com.scrooge.crm.usermanagement.domain.audit.AuditChangeSet;
import com.scrooge.crm.usermanagement.domain.audit.AuditDeliveryOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditDenialReason;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchPolicy;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchResult;
import com.scrooge.crm.usermanagement.domain.audit.AuditDispatchService;
import com.scrooge.crm.usermanagement.domain.audit.AuditEvent;
import com.scrooge.crm.usermanagement.domain.audit.AuditEventNotFoundException;
import com.scrooge.crm.usermanagement.domain.audit.AuditField;
import com.scrooge.crm.usermanagement.domain.audit.AuditIdempotencyKey;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutbox;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxClaimService;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxRepository;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutboxStatus;
import com.scrooge.crm.usermanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.usermanagement.domain.audit.AuditPayload;
import com.scrooge.crm.usermanagement.domain.audit.AuditPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadPort;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadRecord;
import com.scrooge.crm.usermanagement.domain.audit.AuditReadService;
import com.scrooge.crm.usermanagement.domain.audit.AuditRedriveService;
import com.scrooge.crm.usermanagement.domain.audit.AuditSettlement;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Enqueues identity-provider changes inside the business transaction that earned them.
 *
 * <p>{@link Propagation#MANDATORY}, for the same reason as {@link AuditAppendService#append}: a
 * command committed on its own could reach the provider for a local change that then rolled back,
 * and a local change committed without its command would never reach the provider at all. Both
 * must commit together or not at all.
 *
 * <p><b>Commit order.</b> Each enqueue locks the user row and stamps the command with the next
 * place in that user's order ({@link CrmUser#allocateIdentityCommandSequence()}). The lock is held
 * until the enqueuing transaction ends, so a second transaction for the same user waits here until
 * the first has committed or rolled back: a user's sequence order is the order their commands
 * commit, whatever time each transaction read, and commands enqueued in one transaction keep the
 * order they were enqueued in. The dispatcher applies them in that order. A caller that already
 * holds the lock - every mutation, through {@link MutationAuthorizationService} - takes it again at
 * no cost and without changing the lock order.
 *
 * <p>The key is checked only after the lock, so a concurrent enqueue under the same key waits and
 * then finds the first one's committed row instead of colliding with it. The insert is flushed, so
 * any remaining constraint violation surfaces here rather than at commit.
 */
@Service
public class IdentityCommandService {

    private final IdentityCommandOutboxRepository outbox;
    private final CrmUserRepository users;
    private final Clock clock;

    public IdentityCommandService(IdentityCommandOutboxRepository outbox, CrmUserRepository users, Clock clock) {
        this.outbox = outbox;
        this.users = users;
        this.clock = clock;
    }

    /**
     * Enqueues a command, or returns the one an earlier attempt under the same key already
     * committed.
     *
     * @throws IllegalStateException if the user does not exist, or the key already belongs to a
     *         different user or command type
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public IdentityCommandOutbox enqueue(UUID userId, IdentityCommandType type, IdentityCommandKey key) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(key, "key must not be null");

        CrmUser user = users.findAllByIdForUpdate(List.of(userId)).stream()
                .findFirst()
                // Names the type only: the user ID is not this message's business.
                .orElseThrow(() -> new IllegalStateException("identity command for an unknown user: " + type));

        Optional<IdentityCommandOutbox> existing = outbox.findByIdempotencyKey(key.value());
        if (existing.isPresent()) {
            IdentityCommandOutbox command = existing.get();
            if (!command.userId().equals(userId) || command.commandType() != type) {
                throw new IllegalStateException("identity command key already used for a different command: " + type);
            }
            return command;
        }

        long sequence = user.allocateIdentityCommandSequence();
        // Read after the lock, so the creation time is never earlier than a command this one waited for.
        return outbox.saveAndFlush(IdentityCommandOutbox.pending(
                userId, type, key, sequence, clock.instant().truncatedTo(ChronoUnit.MICROS)));
    }
}
