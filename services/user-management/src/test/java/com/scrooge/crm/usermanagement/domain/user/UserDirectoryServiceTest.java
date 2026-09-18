package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.ActorAuthorizationException;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationDecision;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationSnapshot;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizedTarget;
import com.scrooge.crm.usermanagement.domain.authorization.MutationAuthorizationService;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.authorization.UserPermissionPolicy;

import com.scrooge.crm.usermanagement.domain.session.CrmSession;
import com.scrooge.crm.usermanagement.domain.session.CrmSessionRepository;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.SessionActivity;
import com.scrooge.crm.usermanagement.domain.session.SessionIdentity;
import com.scrooge.crm.usermanagement.domain.session.SessionLifecycleService;
import com.scrooge.crm.usermanagement.domain.session.SessionPolicy;
import com.scrooge.crm.usermanagement.domain.session.SessionStatus;
import com.scrooge.crm.usermanagement.domain.session.SessionTerminationReason;
import com.scrooge.crm.usermanagement.domain.session.SessionValidity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Who may read which users, and that a refusal happens before any lookup.
 *
 * <p><b>The repository is a Mockito mock.</b> That its queries really exclude deleted rows is
 * proven in {@code UserProfileApiIT} against PostgreSQL.
 */
class UserDirectoryServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-14T02:00:00Z");

    private final CrmUserRepository users = mock(CrmUserRepository.class);
    private final UserDirectoryService directory = new UserDirectoryService(users, new UserPermissionPolicy());

    private static Actor actor(Role role) {
        UUID id = UUID.randomUUID();
        return new Actor(id, role, new SessionIdentity("sub-" + id, "family-" + id, NOW.minusSeconds(60)));
    }

    private static CrmUser agent() {
        UUID id = UUID.randomUUID();
        return CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", Role.AGENT, NOW);
    }

    @Test
    void administratorsListTheDirectoryInAStableNameOrder() {
        for (Role role : List.of(Role.ADMIN, Role.ROOT_ADMIN)) {
            Page<CrmUser> page = new PageImpl<>(List.of(agent()));
            when(users.findDirectory(any())).thenReturn(page);

            assertThat(directory.list(actor(role), 2, 10)).isSameAs(page);
        }

        ArgumentCaptor<Pageable> requested = ArgumentCaptor.forClass(Pageable.class);
        verify(users, times(2)).findDirectory(requested.capture());
        assertThat(requested.getAllValues()).allSatisfy(pageable -> {
            assertThat(pageable.getPageNumber()).isEqualTo(2);
            assertThat(pageable.getPageSize()).isEqualTo(10);
            assertThat(pageable.getSort()).isEqualTo(Sort.by("lastName", "firstName", "id"));
        });
    }

    @Test
    void anAgentCannotListTheDirectory() {
        assertThatThrownBy(() -> directory.list(actor(Role.AGENT), 0, 20)).isInstanceOf(OperationNotPermittedException.class);
        verifyNoInteractions(users);
    }

    @Test
    void administratorsViewAnyNonDeletedUser() {
        CrmUser target = agent();
        when(users.findInDirectoryById(target.id())).thenReturn(Optional.of(target));

        assertThat(directory.view(actor(Role.ADMIN), target.id()).id()).isEqualTo(target.id());
        assertThat(directory.view(actor(Role.ROOT_ADMIN), target.id()).id()).isEqualTo(target.id());
    }

    @Test
    void anUnknownOrDeletedUserIsNotFoundForAnAdministrator() {
        UUID missing = UUID.randomUUID();
        when(users.findInDirectoryById(missing)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> directory.view(actor(Role.ADMIN), missing)).isInstanceOf(UserNotFoundException.class);
    }

    @Test
    void anAgentReadingAnotherUserIsRefusedWithoutTheTargetBeingLookedUp() {
        assertThatThrownBy(() -> directory.view(actor(Role.AGENT), UUID.randomUUID()))
                .isInstanceOf(OperationNotPermittedException.class);
        verifyNoInteractions(users);
    }

    @Test
    void anAgentMayReadTheirOwnProfileByIdAndThroughTheirProfile() {
        Actor agent = actor(Role.AGENT);
        CrmUser self = agent();
        when(users.findInDirectoryById(agent.userId())).thenReturn(Optional.of(self));

        assertThat(directory.view(agent, agent.userId())).isSameAs(self);
        assertThat(directory.viewOwnProfile(agent)).isSameAs(self);
    }

    @Test
    void anOwnProfileDeletedMidRequestIsNotFound() {
        Actor admin = actor(Role.ADMIN);
        when(users.findInDirectoryById(admin.userId())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> directory.viewOwnProfile(admin)).isInstanceOf(UserNotFoundException.class);
    }
}
