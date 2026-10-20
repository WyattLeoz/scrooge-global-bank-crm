package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.EmailUnavailableException;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandKey;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandOutbox;
import com.scrooge.crm.usermanagement.domain.identity.IdentityCommandType;
import com.scrooge.crm.usermanagement.domain.user.NewUser;
import com.scrooge.crm.usermanagement.domain.authorization.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.user.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.credential.AdminPasswordResetService;
import com.scrooge.crm.usermanagement.domain.credential.MfaRecoveryService;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionService;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionTransition;
import com.scrooge.crm.usermanagement.domain.credential.MfaRecoveryCompletionService;
import com.scrooge.crm.usermanagement.domain.credential.PasswordChangeService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.user.UserNotPendingException;
import com.scrooge.crm.usermanagement.domain.authorization.UserOperation;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.user.UserStatusConflictException;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Transport for the directory, administrative name edits, invitations and account lifecycle: routing,
 * binding, validation, status mapping and what a response may never contain.
 *
 * <p><b>The domain services are Mockito mocks.</b> Permission decisions belong to
 * {@code UserPermissionPolicyTest} and the services' own tests; this proves that a refusal reaches
 * the caller with the right status and that the controller passes the entry-check Actor through
 * untouched.
 */
@WebMvcTest({UserController.class, CurrentUserController.class})
@Import(SecurityConfig.class)
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class, UserDirectoryService.class, UserProfileService.class,
        UserInvitationService.class, UserLifecycleService.class, LogoutService.class, AdminPasswordResetService.class,
        PasswordChangeService.class, MfaRecoveryService.class, MfaRecoveryCompletionService.class, PromotionService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class UserControllerTest {

    private static final String NAME = "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\"}";

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final AuthorizationCheckService checks;
    private final UserDirectoryService directory;
    private final UserProfileService profiles;
    private final UserInvitationService invitations;
    private final UserLifecycleService lifecycle;
    private final AdminPasswordResetService passwordResets;
    private final MfaRecoveryService mfaRecoveries;
    private final PromotionService promotions;
    private Actor admin;

    UserControllerTest(MockMvcTester mvc, JwtDecoder jwtDecoder, AuthorizationCheckService checks,
            UserDirectoryService directory, UserProfileService profiles, UserInvitationService invitations,
            UserLifecycleService lifecycle, AdminPasswordResetService passwordResets, MfaRecoveryService mfaRecoveries,
            PromotionService promotions) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.checks = checks;
        this.directory = directory;
        this.profiles = profiles;
        this.invitations = invitations;
        this.lifecycle = lifecycle;
        this.passwordResets = passwordResets;
        this.mfaRecoveries = mfaRecoveries;
        this.promotions = promotions;
    }

    @BeforeEach
    void signedInAsAdmin() {
        admin = HumanCaller.signIn(jwtDecoder, checks, Role.ADMIN);
    }

    private static CrmUser agent() {
        UUID id = UUID.randomUUID();
        CrmUser user = CrmUser.invite(id, "Ada", "Lovelace", "Ada@Example.test", Role.AGENT, HumanCaller.NOW.minusSeconds(7200));
        user.activate("cognito-sub-secret", HumanCaller.NOW.minusSeconds(3600));
        return user;
    }

    private MvcTestResult rename(String path, String idempotencyKey, String body) {
        var request = mvc.patch().uri(path).header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (idempotencyKey != null) {
            request = request.header("Idempotency-Key", idempotencyKey);
        }
        return request.exchange();
    }

    @Test
    void theDirectoryIsAPageOfContractFieldsOnly() {
        CrmUser agent = agent();
        when(directory.list(admin, 0, 20)).thenReturn(new PageImpl<>(List.of(agent), PageRequest.of(0, 20), 1));

        MvcTestResult response = mvc.get().uri("/api/v1/users").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER).exchange();

        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.items[0].id").isEqualTo(agent.id().toString());
        assertThat(response).bodyJson().extractingPath("$.items[0].status").isEqualTo("ACTIVE");
        assertThat(response).bodyJson().extractingPath("$.items[0].role").isEqualTo("AGENT");
        assertThat(response).bodyJson().extractingPath("$.totalItems").isEqualTo(1);
        assertThat(response).bodyJson().extractingPath("$.page").isEqualTo(0);
        assertThat(response).bodyJson().extractingPath("$.size").isEqualTo(20);
        assertThat(response).bodyText()
                .doesNotContain("cognito").doesNotContain("version").doesNotContain("credentialTransition")
                .doesNotContain("emailNormalized").doesNotContain("deletedAt").doesNotContain("updatedAt");
    }

    @Test
    void pageAndSizeAreBoundFromTheQuery() {
        when(directory.list(admin, 3, 50)).thenReturn(new PageImpl<>(List.of(), PageRequest.of(3, 50), 0));

        assertThat(mvc.get().uri("/api/v1/users?page=3&size=50").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatusOk();
        verify(directory).list(admin, 3, 50);
    }

    @Test
    void anOutOfRangePageOrSizeIsABadRequestAndReachesNoService() {
        for (String query : List.of("page=-1", "size=0", "size=101", "size=abc")) {
            assertThat(mvc.get().uri("/api/v1/users?" + query).header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                    .as(query)
                    .hasStatus(400);
        }
        verifyNoInteractions(directory);
    }

    @Test
    void aDirectoryRefusalIsForbidden() {
        when(directory.list(any(), anyInt(), anyInt())).thenThrow(new OperationNotPermittedException(UserOperation.LIST_USERS));

        assertThat(mvc.get().uri("/api/v1/users").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatus(403).bodyJson().extractingPath("$.code").isEqualTo("FORBIDDEN");
    }

    @Test
    void anUnauthenticatedRequestNeverReachesTheDirectory() {
        assertThat(mvc.get().uri("/api/v1/users")).hasStatus(401);
        verifyNoInteractions(directory);
    }

    @Test
    void aDirectReadReturnsTheUser() {
        CrmUser agent = agent();
        when(directory.view(admin, agent.id())).thenReturn(agent);

        assertThat(mvc.get().uri("/api/v1/users/" + agent.id()).header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatusOk().bodyJson().extractingPath("$.email").isEqualTo("Ada@Example.test");
    }

    @Test
    void anUnknownOrDeletedUserIsNotFoundAndAMalformedIdIsABadRequest() {
        UUID missing = UUID.randomUUID();
        when(directory.view(admin, missing)).thenThrow(new UserNotFoundException(missing));

        assertThat(mvc.get().uri("/api/v1/users/" + missing).header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatus(404).bodyJson().extractingPath("$.code").isEqualTo("USER_NOT_FOUND");
        assertThat(mvc.get().uri("/api/v1/users/not-a-uuid").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatus(400);
    }

    @Test
    void aNameEditPassesTheActorTargetNamesAndIdempotencyKeyThrough() {
        CrmUser agent = agent();
        when(profiles.renameUser(eq(admin), eq(agent.id()), eq(new UserName("Grace", "Hopper")), eq("key-1"), any(CorrelationId.class)))
                .thenReturn(agent);

        assertThat(rename("/api/v1/users/" + agent.id(), "key-1", NAME))
                .hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo(agent.id().toString());
    }

    @Test
    void aNameEditCarryingAProtectedFieldIsRejectedBeforeAnyChange() {
        for (String field : List.of("\"role\":\"ROOT_ADMIN\"", "\"email\":\"x@example.test\"", "\"status\":\"ACTIVE\"",
                "\"id\":\"" + UUID.randomUUID() + "\"")) {
            assertThat(rename("/api/v1/users/" + UUID.randomUUID(), "key-1", "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\"," + field + "}"))
                    .as(field)
                    .hasStatus(400)
                    .bodyText().doesNotContain("ROOT_ADMIN");
        }
        verifyNoInteractions(profiles);
    }

    @Test
    void aNameEditWithoutAValidIdempotencyKeyOrNamesIsABadRequest() {
        String target = "/api/v1/users/" + UUID.randomUUID();

        assertThat(rename(target, null, NAME)).as("missing key").hasStatus(400);
        assertThat(rename(target, " ", NAME)).as("blank key").hasStatus(400);
        assertThat(rename(target, "k".repeat(129), NAME)).as("overlong key").hasStatus(400);
        assertThat(rename(target, "key-1", "{\"firstName\":\" \",\"lastName\":\"Hopper\"}")).as("blank name").hasStatus(400);
        assertThat(rename(target, "key-1", "{\"firstName\":\"" + "G".repeat(51) + "\",\"lastName\":\"Hopper\"}"))
                .as("overlong name").hasStatus(400);
        assertThat(rename(target, "key-1", "{\"firstName\":\"Grace\"}")).as("missing last name").hasStatus(400);
        verifyNoInteractions(profiles);
    }

    @Test
    void aRefusedNameEditIsForbiddenAndADeletedTargetConflicts() {
        UUID refused = UUID.randomUUID();
        UUID deleted = UUID.randomUUID();
        when(profiles.renameUser(any(), eq(refused), any(), any(), any()))
                .thenThrow(new OperationNotPermittedException(UserOperation.UPDATE_USER_NAME));
        when(profiles.renameUser(any(), eq(deleted), any(), any(), any())).thenThrow(new UserDeletedException(deleted));

        assertThat(rename("/api/v1/users/" + refused, "key-1", NAME)).hasStatus(403);
        assertThat(rename("/api/v1/users/" + deleted, "key-2", NAME))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_DELETED");
    }

    private static final String NEW_AGENT =
            "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\",\"email\":\"  Grace@Example.test \",\"role\":\"AGENT\"}";

    private MvcTestResult post(String path, String idempotencyKey, String body) {
        var request = mvc.post().uri(path).header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER);
        if (body != null) {
            request = request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        if (idempotencyKey != null) {
            request = request.header("Idempotency-Key", idempotencyKey);
        }
        return request.exchange();
    }

    private static IdentityCommandOutbox command(IdentityCommandType type) {
        UUID userId = UUID.randomUUID();
        return IdentityCommandOutbox.pending(userId, type, IdentityCommandKey.forRequest(type, userId, "key-1"), 1, HumanCaller.NOW);
    }

    @Test
    void anAdministratorPasswordResetIsAcceptedWithTheQueuedCommand() {
        UUID userId = UUID.randomUUID();
        IdentityCommandOutbox command = command(IdentityCommandType.RESET_PASSWORD);
        when(passwordResets.initiate(eq(admin), eq(userId), eq("key-1"), any(CorrelationId.class))).thenReturn(command);

        assertThat(post("/api/v1/users/" + userId + "/password-resets", "key-1", null))
                .hasStatus(202).bodyJson().extractingPath("$.commandId").isEqualTo(command.id().toString());

        verify(passwordResets).initiate(eq(admin), eq(userId), eq("key-1"), any(CorrelationId.class));
    }

    @Test
    void anAdministratorMfaRecoveryRequiresConfirmationAndReturnsAGeneratedReference() {
        UUID userId = UUID.randomUUID();
        IdentityCommandOutbox command = command(IdentityCommandType.RESET_MFA);
        when(mfaRecoveries.start(eq(admin), eq(userId), eq(true), eq("key-1"), any(CorrelationId.class)))
                .thenReturn(command);

        assertThat(post("/api/v1/users/" + userId + "/mfa-recoveries", "key-1",
                "{\"identityVerified\":true}"))
                .hasStatus(202).bodyJson().extractingPath("$.commandId").isEqualTo(command.id().toString());

        verify(mfaRecoveries).start(eq(admin), eq(userId), eq(true), eq("key-1"), any(CorrelationId.class));
        assertThat(post("/api/v1/users/" + userId + "/mfa-recoveries", "key-2", "{}"))
                .hasStatus(400);
        assertThat(post("/api/v1/users/" + userId + "/mfa-recoveries", "key-3", "{\"identityVerified\":false}"))
                .hasStatus(400);
        assertThat(post("/api/v1/users/" + userId + "/mfa-recoveries", "key-1", "{\"identityVerified\":true}"))
                .hasStatus(202).bodyJson().extractingPath("$.recoveryReference").isEqualTo(command.id().toString());
    }

    @Test
    void promotionCancellationReturnsTheMinimalTransitionAndForwardsTheRootActor() {
        UUID userId = UUID.randomUUID();
        UUID transitionId = UUID.randomUUID();
        Actor root = HumanCaller.signIn(jwtDecoder, checks, Role.ROOT_ADMIN);
        PromotionTransition transition = PromotionTransition.start(transitionId, "promotion-1", userId,
                UUID.randomUUID(), HumanCaller.NOW);
        transition.cancel(HumanCaller.NOW.plusSeconds(1));
        when(promotions.cancel(eq(root), eq(userId), eq(transitionId), any(CorrelationId.class))).thenReturn(transition);

        MvcTestResult response = mvc.delete().uri("/api/v1/users/" + userId + "/promotion-transitions/" + transitionId)
                .header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER).exchange();

        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.transitionId").isEqualTo(transitionId.toString());
        assertThat(response).bodyJson().extractingPath("$.status").isEqualTo("CANCELLED");

        verify(promotions).cancel(eq(root), eq(userId), eq(transitionId), any(CorrelationId.class));
    }

    @Test
    void promotionStartAndCompletionForwardTheRootAndExposeOnlyTransitionState() {
        UUID userId = UUID.randomUUID();
        UUID transitionId = UUID.randomUUID();
        Actor root = HumanCaller.signIn(jwtDecoder, checks, Role.ROOT_ADMIN);
        PromotionTransition transition = PromotionTransition.start(transitionId, "promotion-1", userId,
                UUID.randomUUID(), HumanCaller.NOW);
        when(promotions.start(eq(root), eq(userId), eq("key-1"), any(CorrelationId.class))).thenReturn(transition);

        assertThat(post("/api/v1/users/" + userId + "/promotion-transitions", "key-1", null))
                .hasStatus(202).bodyJson().extractingPath("$.status").isEqualTo("PENDING");
        verify(promotions).start(eq(root), eq(userId), eq("key-1"), any(CorrelationId.class));

        transition.recordBlock(true, 0, HumanCaller.NOW);
        transition.complete(HumanCaller.NOW);
        when(promotions.complete(eq(root), eq(userId), eq(transitionId), any(CorrelationId.class))).thenReturn(transition);

        MvcTestResult response = post("/api/v1/users/" + userId + "/promotion-transitions/" + transitionId + "/complete", null, null);

        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.status").isEqualTo("COMPLETED");
        assertThat(response).bodyText().doesNotContain("assignment").doesNotContain("client");
        verify(promotions).complete(eq(root), eq(userId), eq(transitionId), any(CorrelationId.class));
    }

    @Test
    void aCreationIsAcceptedWithItsCommandAndPassesTheActorTrimmedDetailsAndKeyThrough() {
        IdentityCommandOutbox command = command(IdentityCommandType.CREATE_USER);
        when(invitations.create(eq(admin), eq(new NewUser(new UserName("Grace", "Hopper"), "Grace@Example.test", Role.AGENT)),
                eq("key-1"), any(CorrelationId.class))).thenReturn(command);

        MvcTestResult response = post("/api/v1/users", "key-1", NEW_AGENT);

        assertThat(response).hasStatus(202).bodyJson().extractingPath("$.commandId").isEqualTo(command.id().toString());
        assertThat(response).bodyJson().extractingPath("$.status").isEqualTo("ACCEPTED");
    }

    @Test
    void aCreationCarryingAnyFieldOutsideTheAllowlistIsRejectedBeforeAnyChange() {
        for (String field : List.of("\"status\":\"ACTIVE\"", "\"id\":\"" + UUID.randomUUID() + "\"",
                "\"cognitoSub\":\"sub\"", "\"onboardingCompletedAt\":\"2026-09-15T00:00:00Z\"")) {
            assertThat(post("/api/v1/users", "key-1", NEW_AGENT.replace("}", "," + field + "}")))
                    .as(field)
                    .hasStatus(400);
        }
        verifyNoInteractions(invitations);
    }

    @Test
    void rootCannotBeRequestedAndAnInvalidCreationIsABadRequest() {
        String valid = "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\",\"email\":\"grace@example.test\",\"role\":\"AGENT\"}";

        assertThat(post("/api/v1/users", "key-1", valid.replace("AGENT", "ROOT_ADMIN")))
                .as("root").hasStatus(400).bodyText().doesNotContain("ROOT_ADMIN");
        assertThat(post("/api/v1/users", "key-1", valid.replace("AGENT", "SUPERUSER"))).as("unknown role").hasStatus(400);
        assertThat(post("/api/v1/users", "key-1", valid.replace(",\"role\":\"AGENT\"", ""))).as("missing role").hasStatus(400);
        assertThat(post("/api/v1/users", "key-1", valid.replace("grace@example.test", "not-an-email"))).as("email").hasStatus(400);
        assertThat(post("/api/v1/users", "key-1", valid.replace("grace@example.test", "a".repeat(244) + "@example.test")))
                .as("overlong email").hasStatus(400);
        assertThat(post("/api/v1/users", "key-1", valid.replace("\"Grace\"", "\" \""))).as("blank name").hasStatus(400);
        assertThat(post("/api/v1/users", null, valid)).as("missing key").hasStatus(400);
        verifyNoInteractions(invitations);
    }

    @Test
    void aRefusedCreationIsForbidden() {
        when(invitations.create(any(), any(), any(), any())).thenThrow(new OperationNotPermittedException(UserOperation.CREATE_USER));

        assertThat(post("/api/v1/users", "key-1", NEW_AGENT.replace("AGENT", "ADMIN")))
                .hasStatus(403).bodyJson().extractingPath("$.code").isEqualTo("FORBIDDEN");
    }

    @Test
    void aReservedEmailConflictsWithoutEchoingTheAddress() {
        when(invitations.create(any(), any(), any(), any())).thenThrow(new EmailUnavailableException());

        MvcTestResult response = post("/api/v1/users", "key-1", NEW_AGENT);

        assertThat(response).hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("EMAIL_UNAVAILABLE");
        assertThat(response).bodyText().doesNotContainIgnoringCase("example.test");
    }

    @Test
    void aResendIsAcceptedForTheTargetWithTheActorAndKey() {
        IdentityCommandOutbox command = command(IdentityCommandType.RESEND_INVITATION);
        UUID target = command.userId();
        when(invitations.resend(eq(admin), eq(target), eq("key-1"), any(CorrelationId.class))).thenReturn(command);

        assertThat(post("/api/v1/users/" + target + "/invitation-resends", "key-1", null))
                .hasStatus(202).bodyJson().extractingPath("$.commandId").isEqualTo(command.id().toString());
    }

    @Test
    void aResendRefusalIsForbiddenNotFoundDeletedOrNotPending() {
        UUID refused = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        UUID deleted = UUID.randomUUID();
        UUID onboarded = UUID.randomUUID();
        when(invitations.resend(any(), eq(refused), any(), any())).thenThrow(new OperationNotPermittedException(UserOperation.RESEND_INVITATION));
        when(invitations.resend(any(), eq(missing), any(), any())).thenThrow(new UserNotFoundException(missing));
        when(invitations.resend(any(), eq(deleted), any(), any())).thenThrow(new UserDeletedException(deleted));
        when(invitations.resend(any(), eq(onboarded), any(), any())).thenThrow(new UserNotPendingException(onboarded));

        assertThat(post("/api/v1/users/" + refused + "/invitation-resends", "key-1", null)).hasStatus(403);
        assertThat(post("/api/v1/users/" + missing + "/invitation-resends", "key-1", null)).hasStatus(404);
        assertThat(post("/api/v1/users/" + deleted + "/invitation-resends", "key-1", null))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_DELETED");
        assertThat(post("/api/v1/users/" + onboarded + "/invitation-resends", "key-1", null))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_NOT_PENDING");
    }

    @Test
    void aResendWithoutAnIdempotencyKeyOrWithAMalformedIdIsABadRequest() {
        assertThat(post("/api/v1/users/" + UUID.randomUUID() + "/invitation-resends", null, null)).hasStatus(400);
        assertThat(post("/api/v1/users/not-a-uuid/invitation-resends", "key-1", null)).hasStatus(400);
        verifyNoInteractions(invitations);
    }

    private MvcTestResult delete(String target, String idempotencyKey) {
        var request = mvc.delete().uri("/api/v1/users/" + target).header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER);
        if (idempotencyKey != null) {
            request = request.header("Idempotency-Key", idempotencyKey);
        }
        return request.exchange();
    }

    @Test
    void disableEnableAndDeleteAreAcceptedWithTheirCommandsForTheActorTargetAndKey() {
        UUID target = UUID.randomUUID();
        IdentityCommandOutbox disable = command(IdentityCommandType.DISABLE_USER);
        IdentityCommandOutbox enable = command(IdentityCommandType.ENABLE_USER);
        IdentityCommandOutbox deletion = command(IdentityCommandType.DISABLE_USER);
        when(lifecycle.disable(eq(admin), eq(target), eq("key-1"), any(CorrelationId.class))).thenReturn(disable);
        when(lifecycle.enable(eq(admin), eq(target), eq("key-2"), any(CorrelationId.class))).thenReturn(enable);
        when(lifecycle.delete(eq(admin), eq(target), eq("key-3"), any(CorrelationId.class))).thenReturn(deletion);

        assertThat(post("/api/v1/users/" + target + "/disable", "key-1", null))
                .hasStatus(202).bodyJson().extractingPath("$.commandId").isEqualTo(disable.id().toString());
        assertThat(post("/api/v1/users/" + target + "/enable", "key-2", null))
                .hasStatus(202).bodyJson().extractingPath("$.commandId").isEqualTo(enable.id().toString());
        MvcTestResult deleted = delete(target.toString(), "key-3");
        assertThat(deleted).hasStatus(202).bodyJson().extractingPath("$.commandId").isEqualTo(deletion.id().toString());
        assertThat(deleted).bodyJson().extractingPath("$.status").isEqualTo("ACCEPTED");
    }

    @Test
    void aStatusInTheRequestBodyIsNeverASourceForTheLifecycleChange() {
        UUID target = UUID.randomUUID();
        when(lifecycle.disable(eq(admin), eq(target), eq("key-1"), any(CorrelationId.class)))
                .thenReturn(command(IdentityCommandType.DISABLE_USER));

        // The operations take no body; the route alone names the change.
        assertThat(post("/api/v1/users/" + target + "/disable", "key-1", "{\"status\":\"ACTIVE\",\"role\":\"ROOT_ADMIN\"}"))
                .hasStatus(202);
        verify(lifecycle).disable(eq(admin), eq(target), eq("key-1"), any(CorrelationId.class));
    }

    @Test
    void aLifecycleRequestWithoutAValidIdempotencyKeyOrWithAMalformedIdIsABadRequest() {
        String target = UUID.randomUUID().toString();
        for (String key : java.util.Arrays.asList(null, " ", "k".repeat(129))) {
            assertThat(post("/api/v1/users/" + target + "/disable", key, null)).as("disable key " + key).hasStatus(400);
            assertThat(post("/api/v1/users/" + target + "/enable", key, null)).as("enable key " + key).hasStatus(400);
            assertThat(delete(target, key)).as("delete key " + key).hasStatus(400);
        }
        assertThat(post("/api/v1/users/not-a-uuid/disable", "key-1", null)).hasStatus(400);
        assertThat(post("/api/v1/users/not-a-uuid/enable", "key-1", null)).hasStatus(400);
        assertThat(delete("not-a-uuid", "key-1")).hasStatus(400);
        verifyNoInteractions(lifecycle);
    }

    @Test
    void aLifecycleRefusalIsForbiddenNotFoundDeletedOrAStatusConflict() {
        UUID refused = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        UUID deleted = UUID.randomUUID();
        UUID notActive = UUID.randomUUID();
        when(lifecycle.disable(any(), eq(refused), any(), any())).thenThrow(new OperationNotPermittedException(UserOperation.DISABLE_USER));
        when(lifecycle.disable(any(), eq(missing), any(), any())).thenThrow(new UserNotFoundException(missing));
        when(lifecycle.disable(any(), eq(notActive), any(), any())).thenThrow(new UserStatusConflictException(notActive));
        when(lifecycle.enable(any(), eq(deleted), any(), any())).thenThrow(new UserDeletedException(deleted));
        when(lifecycle.delete(any(), eq(deleted), any(), any())).thenThrow(new UserDeletedException(deleted));
        when(lifecycle.delete(any(), eq(refused), any(), any())).thenThrow(new OperationNotPermittedException(UserOperation.DELETE_USER));

        assertThat(post("/api/v1/users/" + refused + "/disable", "key-1", null))
                .hasStatus(403).bodyJson().extractingPath("$.code").isEqualTo("FORBIDDEN");
        assertThat(post("/api/v1/users/" + missing + "/disable", "key-1", null))
                .hasStatus(404).bodyJson().extractingPath("$.code").isEqualTo("USER_NOT_FOUND");
        assertThat(post("/api/v1/users/" + notActive + "/disable", "key-1", null))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_STATUS_CONFLICT");
        assertThat(post("/api/v1/users/" + deleted + "/enable", "key-1", null))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_DELETED");
        assertThat(delete(deleted.toString(), "key-1"))
                .hasStatus(409).bodyJson().extractingPath("$.code").isEqualTo("USER_DELETED");
        assertThat(delete(refused.toString(), "key-1")).hasStatus(403);
    }

    @Test
    void anUnauthenticatedLifecycleRequestNeverReachesTheService() {
        String target = "/api/v1/users/" + UUID.randomUUID();

        assertThat(mvc.post().uri(target + "/disable").header("Idempotency-Key", "key-1")).hasStatus(401);
        assertThat(mvc.post().uri(target + "/enable").header("Idempotency-Key", "key-1")).hasStatus(401);
        assertThat(mvc.delete().uri(target).header("Idempotency-Key", "key-1")).hasStatus(401);
        verifyNoInteractions(lifecycle);
    }
}
