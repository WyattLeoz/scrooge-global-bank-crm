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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Renames change only the locked row the recheck returns, audit exactly the names that changed,
 * and audit nothing for a no-op or a refusal.
 *
 * <p><b>The recheck and the audit journal are Mockito mocks.</b> Locking, transaction membership
 * and the stored outbox row are proven in {@code UserProfileApiIT}.
 */
class UserProfileServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-14T02:00:00Z");
    private static final CorrelationId CORRELATION = new CorrelationId("correlation-1");
    private static final String KEY = "request-key-1";

    private final MutationAuthorizationService authorization = mock(MutationAuthorizationService.class);
    private final AuditAppendService audit = mock(AuditAppendService.class);
    private final UserProfileService profiles = new UserProfileService(authorization, audit, Clock.fixed(NOW, ZoneOffset.UTC));

    private static CrmUser active(Role role) {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "user-" + id + "@example.test", role, NOW.minus(Duration.ofDays(1)));
        user.activate("sub-" + id, NOW.minus(Duration.ofHours(1)));
        return user;
    }

    private static Actor signedIn(CrmUser user) {
        return new Actor(user.id(), user.role(), new SessionIdentity(user.cognitoSub(), "family-" + user.id(), NOW.minusSeconds(60)));
    }

    @Test
    void anAuthorisedRenameChangesTheLockedTargetAndAuditsOnlyTheChangedName() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(admin);
        when(authorization.authorize(actor, UserOperation.UPDATE_USER_NAME, agent.id())).thenReturn(new AuthorizedTarget(admin, agent));

        CrmUser renamed = profiles.renameUser(actor, agent.id(), new UserName("Grace", "Lovelace"), KEY, CORRELATION);

        assertThat(renamed.id()).isEqualTo(agent.id());
        assertThat(agent.firstName()).isEqualTo("Grace");
        assertThat(agent.updatedAt()).isEqualTo(NOW);
        verify(audit).append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_PROFILE_UPDATED, KEY),
                AuditAction.USER_PROFILE_UPDATED,
                AuditOutcome.SUCCEEDED,
                admin.id(),
                agent.id(),
                CORRELATION,
                AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.FIRST_NAME, "Ada", "Grace"))));
    }

    @Test
    void renamingToTheCurrentNamesChangesNothingAndIsNotAudited() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser agent = active(Role.AGENT);
        Instant before = agent.updatedAt();
        when(authorization.authorize(any(), any(), any())).thenReturn(new AuthorizedTarget(admin, agent));

        profiles.renameUser(signedIn(admin), agent.id(), new UserName("Ada", "Lovelace"), KEY, CORRELATION);

        assertThat(agent.updatedAt()).isEqualTo(before);
        verifyNoInteractions(audit);
    }

    @Test
    void aRefusedRenameChangesNothingAndIsNotAudited() {
        CrmUser admin = active(Role.ADMIN);
        CrmUser otherAdmin = active(Role.ADMIN);
        when(authorization.authorize(any(), eq(UserOperation.UPDATE_USER_NAME), eq(otherAdmin.id())))
                .thenThrow(new OperationNotPermittedException(UserOperation.UPDATE_USER_NAME));

        assertThatThrownBy(() -> profiles.renameUser(signedIn(admin), otherAdmin.id(), new UserName("Eve", "X"), KEY, CORRELATION))
                .isInstanceOf(OperationNotPermittedException.class);
        assertThat(otherAdmin.firstName()).isEqualTo("Ada");
        verifyNoInteractions(audit);
    }

    @Test
    void aSelfRenameIsRecheckedAsTheActorsOwnOperationAndAuditedWithThemAsBothActorAndTarget() {
        CrmUser agent = active(Role.AGENT);
        Actor actor = signedIn(agent);
        when(authorization.authorizeOwn(actor, UserOperation.UPDATE_OWN_NAME)).thenReturn(agent);

        profiles.renameOwn(actor, new UserName("Ada", "Byron"), KEY, CORRELATION);

        assertThat(agent.lastName()).isEqualTo("Byron");
        verify(audit).append(
                AuditIdempotencyKey.forRequest(AuditAction.USER_PROFILE_UPDATED, KEY),
                AuditAction.USER_PROFILE_UPDATED,
                AuditOutcome.SUCCEEDED,
                agent.id(),
                agent.id(),
                CORRELATION,
                AuditPayload.of(AuditChangeSet.of(new AuditChange(AuditField.LAST_NAME, "Lovelace", "Byron"))));
    }
}
