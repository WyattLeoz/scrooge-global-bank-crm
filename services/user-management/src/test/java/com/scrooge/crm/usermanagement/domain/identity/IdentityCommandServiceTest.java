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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/**
 * Enqueueing, its idempotency and its per-user sequence, against mocked repositories. That the lock
 * orders concurrent transactions, and that the row commits or rolls back with the business
 * transaction, is proven in {@code IdentityCommandDispatchIT}.
 */
class IdentityCommandServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-15T02:00:00Z");
    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID OTHER_USER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final IdentityCommandOutboxRepository outbox = mock(IdentityCommandOutboxRepository.class);
    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final IdentityCommandService commands =
            new IdentityCommandService(outbox, users, Clock.fixed(NOW, ZoneOffset.UTC));

    /** A user the service can lock, returned by the locking query. */
    private CrmUser lockable(UUID id) {
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", Role.AGENT, NOW);
        when(users.findAllByIdForUpdate(List.of(id))).thenReturn(List.of(user));
        return user;
    }

    private void savesWhatItIsGiven() {
        when(outbox.saveAndFlush(any(IdentityCommandOutbox.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void aNewCommandIsSavedPendingAndDispatchableAtOnce() {
        lockable(USER);
        IdentityCommandKey key = IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, USER, "request-1");
        when(outbox.findByIdempotencyKey(key.value())).thenReturn(Optional.empty());
        savesWhatItIsGiven();

        IdentityCommandOutbox command = commands.enqueue(USER, IdentityCommandType.DISABLE_USER, key);

        assertThat(command.status()).isEqualTo(IdentityCommandStatus.PENDING);
        assertThat(command.userId()).isEqualTo(USER);
        assertThat(command.commandType()).isEqualTo(IdentityCommandType.DISABLE_USER);
        assertThat(command.idempotencyKey()).isEqualTo(key.value());
        assertThat(command.nextAttemptAt()).isEqualTo(NOW);
        assertThat(command.userSequence()).isEqualTo(1);
        verify(outbox).saveAndFlush(command);
    }

    @Test
    void oneUsersCommandsTakeConsecutiveSequencesUnderTheUserLock() {
        CrmUser user = lockable(USER);
        IdentityCommandKey enableKey = IdentityCommandKey.forRequest(IdentityCommandType.ENABLE_USER, USER, "request-1");
        IdentityCommandKey disableKey = IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, USER, "request-2");
        when(outbox.findByIdempotencyKey(any())).thenReturn(Optional.empty());
        savesWhatItIsGiven();

        IdentityCommandOutbox enable = commands.enqueue(USER, IdentityCommandType.ENABLE_USER, enableKey);
        IdentityCommandOutbox disable = commands.enqueue(USER, IdentityCommandType.DISABLE_USER, disableKey);

        assertThat(enable.userSequence()).isEqualTo(1);
        assertThat(disable.userSequence()).isEqualTo(2);
        assertThat(user.identityCommandSequence()).isEqualTo(2);
        // The lock comes first, so a concurrent enqueue under the same key finds this one's committed row.
        InOrder order = inOrder(users, outbox);
        order.verify(users).findAllByIdForUpdate(List.of(USER));
        order.verify(outbox).findByIdempotencyKey(enableKey.value());
    }

    @Test
    void enqueueingTheSameOperationAgainReturnsTheExistingCommandWithoutANewSequence() {
        CrmUser user = lockable(USER);
        IdentityCommandKey key = IdentityCommandKey.once(IdentityCommandType.CREATE_USER, USER);
        IdentityCommandOutbox existing = IdentityCommandOutbox.pending(USER, IdentityCommandType.CREATE_USER, key, 1, NOW);
        when(outbox.findByIdempotencyKey(key.value())).thenReturn(Optional.of(existing));

        assertThat(commands.enqueue(USER, IdentityCommandType.CREATE_USER, key)).isSameAs(existing);
        assertThat(user.identityCommandSequence()).isZero();
        verify(outbox, never()).saveAndFlush(any());
    }

    @Test
    void aKeyAlreadyHeldByAnotherUserOrCommandTypeIsRefused() {
        lockable(USER);
        lockable(OTHER_USER);
        IdentityCommandKey key = IdentityCommandKey.once(IdentityCommandType.CREATE_USER, USER);
        IdentityCommandOutbox existing = IdentityCommandOutbox.pending(USER, IdentityCommandType.CREATE_USER, key, 1, NOW);
        when(outbox.findByIdempotencyKey(key.value())).thenReturn(Optional.of(existing));

        assertThatIllegalStateException().isThrownBy(() -> commands.enqueue(OTHER_USER, IdentityCommandType.CREATE_USER, key));
        assertThatIllegalStateException().isThrownBy(() -> commands.enqueue(USER, IdentityCommandType.DISABLE_USER, key));
        verify(outbox, never()).saveAndFlush(any());
    }

    @Test
    void aCommandForAnUnknownUserIsRefused() {
        when(users.findAllByIdForUpdate(List.of(USER))).thenReturn(List.of());

        assertThatIllegalStateException().isThrownBy(() -> commands.enqueue(USER, IdentityCommandType.DISABLE_USER,
                IdentityCommandKey.forRequest(IdentityCommandType.DISABLE_USER, USER, "request-1")));
        verify(outbox, never()).saveAndFlush(any());
    }
}
