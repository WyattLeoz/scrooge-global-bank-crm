package com.scrooge.crm.clientmanagement.domain.security;

import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDenialReason;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDependencyException;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationFailureReason;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.security.CurrentSessionRejectedException;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.LegalEntityContext;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class ClientOperationAuthorizationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-18T06:00:00Z");
    private static final UUID USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private final CurrentUserAuthorizationPort authorization = mock(CurrentUserAuthorizationPort.class);
    private final AuthorizationAuditOutboxPort audits = mock(AuthorizationAuditOutboxPort.class);
    private final LegalEntityContext legalEntity = new LegalEntityContext("SG-TEST-ENTITY");
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final AuthorizationAuditRecorder auditRecorder = new AuthorizationAuditRecorder(audits, legalEntity, clock);
    private final ClientOperationAuthorizationService service = new ClientOperationAuthorizationService(
        authorization,
        auditRecorder,
        legalEntity
    );

    @BeforeEach
    void activeAgentIsCurrent() {
        when(authorization.check(any())).thenReturn(granted(UserRole.AGENT, UserAccountStatus.ACTIVE));
    }

    @Test
    void enabledActiveAgentReceivesTrustedCurrentUserAndDeploymentEntity() {
        Actor actor = service.authorizeApiRequest(identity(), true, "correlation-1");

        assertThat(actor.userId()).isEqualTo(USER_ID);
        assertThat(actor.legalEntityId()).isEqualTo("SG-TEST-ENTITY");
        verify(authorization).check(new AuthorizationCheck(
            "cognito-sub",
            "refresh-family-id",
            NOW.minusSeconds(60),
            true,
            true
        ));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = UserRole.class, names = {"ADMIN", "ROOT_ADMIN"})
    void reassignmentIsAnExplicitAdministratorExceptionAndRechecksCurrentRole(UserRole role) {
        when(authorization.check(any())).thenReturn(granted(role, UserAccountStatus.ACTIVE));
        Actor admin = service.authorizeReassignment(identity(), true, "handover");
        assertThat(admin.role()).isEqualTo(role);
        assertThat(service.reauthorizeReassignment(admin, "handover-recheck").role()).isEqualTo(role);
        assertThatThrownBy(() -> service.reauthorizeMutation(admin, legalEntity.id(), "profile-edit"))
                .isInstanceOf(ClientForbiddenException.class);
        when(authorization.check(any())).thenReturn(granted(UserRole.AGENT, UserAccountStatus.ACTIVE));
        assertThatThrownBy(() -> service.reauthorizeReassignment(admin, "demoted-admin"))
                .isInstanceOf(ClientForbiddenException.class);
    }

    @Test
    void agentsCannotUseReassignmentEvenForTheirOwnClients() {
        assertThatThrownBy(() -> service.authorizeReassignment(identity(), true, "agent-handover"))
                .isInstanceOf(ClientForbiddenException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = UserRole.class, names = {"ADMIN", "ROOT_ADMIN"})
    void administratorsReadWithTheirLiveRoleButCannotMutateEvenWithActivityHeader(UserRole role) {
        when(authorization.check(any())).thenReturn(granted(role, UserAccountStatus.ACTIVE));
        Actor reader = service.authorizeApiRequest(identity(), true, "admin-read", true);
        assertThat(reader.role()).isEqualTo(role);
        assertThat(service.reauthorizeRead(reader, legalEntity.id(), "admin-read-again").role()).isEqualTo(role);
        assertThatThrownBy(() -> service.reauthorizeMutation(reader, legalEntity.id(), "admin-write"))
            .isInstanceOf(ClientForbiddenException.class);
        assertThatThrownBy(() -> service.authorizeApiRequest(identity(), false, "admin-write-no-header", false))
            .isInstanceOf(ClientForbiddenException.class);
        when(authorization.check(any())).thenReturn(granted(UserRole.AGENT, UserAccountStatus.ACTIVE));
        assertThat(service.reauthorizeRead(reader, legalEntity.id(), "role-changed").role()).isEqualTo(UserRole.AGENT);
    }

    @Test
    void inactiveUserIsForbiddenAndDenialIsAuditedWithoutSessionIdentifier() {
        when(authorization.check(any())).thenReturn(denied(AuthorizationDenialReason.ACCOUNT_NOT_ACTIVE));

        assertThatThrownBy(() -> service.authorizeApiRequest(identity(), false, "correlation-2"))
            .isInstanceOf(ClientForbiddenException.class);

        AuthorizationAuditEvent event = capturedAudit();
        assertThat(event.outcome()).isEqualTo(AuthorizationAuditOutcome.DENIED);
        assertThat(event.reason()).isEqualTo("ACCOUNT_NOT_ACTIVE");
        assertThat(event.actorReference()).isEqualTo("cognito-sub");
        assertThat(event.toString()).doesNotContain("refresh-family-id");
    }

    @Test
    void currentAdminRoleCannotUseStaleAgentTokenAuthority() {
        when(authorization.check(any())).thenReturn(granted(UserRole.ADMIN, UserAccountStatus.ACTIVE));

        assertThatThrownBy(() -> service.authorizeApiRequest(identity(), true, "correlation-3"))
            .isInstanceOf(ClientForbiddenException.class);

        assertThat(capturedAudit().reason()).isEqualTo("ROLE_NOT_AGENT");
    }

    @Test
    void rootAdminIsForbiddenNotReportedAsDependencyFailure() {
        when(authorization.check(any())).thenReturn(granted(UserRole.ROOT_ADMIN, UserAccountStatus.ACTIVE));

        assertThatThrownBy(() -> service.authorizeApiRequest(identity(), true, "correlation-root"))
            .isInstanceOf(ClientForbiddenException.class);

        assertThat(capturedAudit().reason()).isEqualTo("ROLE_NOT_AGENT");
    }

    @Test
    void sessionDenialRequiresReauthentication() {
        when(authorization.check(any())).thenReturn(denied(AuthorizationDenialReason.SESSION_TERMINATED));

        assertThatThrownBy(() -> service.authorizeApiRequest(identity(), true, "correlation-4"))
            .isInstanceOf(CurrentSessionRejectedException.class);
        assertThat(capturedAudit().reason()).isEqualTo("SESSION_TERMINATED");
    }

    @Test
    void resourceEntityMismatchIsForbiddenAndAudited() {
        Actor actor = service.authorizeApiRequest(identity(), true, "correlation-5a");

        assertThatThrownBy(() -> service.reauthorizeMutation(actor, "SG-OTHER-ENTITY", "correlation-5b"))
            .isInstanceOf(ClientForbiddenException.class);

        assertThat(capturedAudit().reason()).isEqualTo("ENTITY_MISMATCH");
    }

    @Test
    void timeoutFailsClosedAndCreatesFailedAuditIntent(CapturedOutput output) {
        when(authorization.check(any())).thenThrow(new AuthorizationDependencyException(
            AuthorizationFailureReason.DEPENDENCY_TIMEOUT,
            new HttpTimeoutException("synthetic timeout")
        ));

        assertThatThrownBy(() -> service.authorizeApiRequest(identity(), true, "correlation-6"))
            .isInstanceOf(DependencyUnavailableException.class);

        AuthorizationAuditEvent event = capturedAudit();
        assertThat(event.outcome()).isEqualTo(AuthorizationAuditOutcome.FAILED);
        assertThat(event.reason()).isEqualTo("DEPENDENCY_TIMEOUT");
        assertThat(output).contains("User Management did not confirm the caller, so the request is refused: DEPENDENCY_TIMEOUT (HttpTimeoutException)")
            .doesNotContain("cognito-sub").doesNotContain("refresh-family-id");
    }

    @Test
    void dependencyFailureFailsClosedAndCreatesFailedAuditIntent() {
        when(authorization.check(any())).thenThrow(new AuthorizationDependencyException(
            AuthorizationFailureReason.DEPENDENCY_UNAVAILABLE,
            new IllegalStateException("synthetic outage")
        ));

        assertThatThrownBy(() -> service.authorizeApiRequest(identity(), true, "correlation-7"))
            .isInstanceOf(DependencyUnavailableException.class);
        assertThat(capturedAudit().reason()).isEqualTo("DEPENDENCY_UNAVAILABLE");
    }

    @Test
    void eachMutationRechecksCurrentStateImmediatelyBeforeEntityPolicy() {
        Actor actor = service.authorizeApiRequest(identity(), true, "correlation-8a");

        service.reauthorizeMutation(actor, "SG-TEST-ENTITY", "correlation-8b");
        service.reauthorizeMutation(actor, "SG-TEST-ENTITY", "correlation-8c");

        verify(authorization, times(3)).check(any());
    }

    @Test
    void historyReauthorizationDoesNotCountAsUserActivity() {
        Actor actor = service.authorizeApiRequest(identity(), false, "history-1");
        service.reauthorizeRead(actor, "SG-TEST-ENTITY", "history-2");
        ArgumentCaptor<AuthorizationCheck> checks = ArgumentCaptor.forClass(AuthorizationCheck.class);
        verify(authorization, times(2)).check(checks.capture());
        assertThat(checks.getAllValues()).allSatisfy(check -> assertThat(check.userInitiated()).isFalse());
    }

    private AccessTokenIdentity identity() {
        return new AccessTokenIdentity(
            "cognito-sub",
            "refresh-family-id",
            NOW.minusSeconds(60),
            "frontend-client",
            Set.of("client-management/clients.write")
        );
    }

    private AuthorizationDecision granted(UserRole role, UserAccountStatus status) {
        return new AuthorizationDecision(true, USER_ID, role, status, null, NOW);
    }

    private AuthorizationDecision denied(AuthorizationDenialReason reason) {
        return new AuthorizationDecision(false, null, null, null, reason, NOW);
    }

    private AuthorizationAuditEvent capturedAudit() {
        ArgumentCaptor<AuthorizationAuditEvent> captor = ArgumentCaptor.forClass(AuthorizationAuditEvent.class);
        verify(audits).append(captor.capture());
        return captor.getValue();
    }
}
