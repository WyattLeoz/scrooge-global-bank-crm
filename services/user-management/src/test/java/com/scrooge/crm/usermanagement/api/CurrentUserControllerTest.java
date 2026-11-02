package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.user.CrmUser;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.domain.session.LogoutService;
import com.scrooge.crm.usermanagement.domain.session.PageHiddenService;
import com.scrooge.crm.usermanagement.domain.user.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.user.UserInvitationService;
import com.scrooge.crm.usermanagement.domain.user.UserLifecycleService;
import com.scrooge.crm.usermanagement.domain.user.UserName;
import com.scrooge.crm.usermanagement.domain.user.UserProfileService;
import com.scrooge.crm.usermanagement.domain.credential.PasswordChangeService;
import com.scrooge.crm.usermanagement.domain.credential.AdminPasswordResetService;
import com.scrooge.crm.usermanagement.domain.credential.MfaRecoveryService;
import com.scrooge.crm.usermanagement.domain.credential.MfaRecoveryCompletionService;
import com.scrooge.crm.usermanagement.domain.promotion.PromotionService;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * Transport for the signed-in user's own profile: it always acts on the entry-check Actor, accepts
 * no user ID, and a name edit cannot carry any other field.
 *
 * <p><b>The domain services are Mockito mocks</b>, as in {@code UserControllerTest}.
 */
@WebMvcTest({UserController.class, CurrentUserController.class})
@Import(SecurityConfig.class)
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class, UserDirectoryService.class, UserProfileService.class,
        UserInvitationService.class, UserLifecycleService.class, LogoutService.class, PasswordChangeService.class,
        AdminPasswordResetService.class, MfaRecoveryService.class, MfaRecoveryCompletionService.class, PromotionService.class,
        PageHiddenService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class CurrentUserControllerTest {

    private static final String NAME = "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\"}";

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final AuthorizationCheckService checks;
    private final UserDirectoryService directory;
    private final UserProfileService profiles;
    private final LogoutService logout;
    private final MfaRecoveryCompletionService mfaRecoveries;
    private final PasswordChangeService passwords;
    private final PageHiddenService pageHidden;
    private Actor agent;

    CurrentUserControllerTest(MockMvcTester mvc, JwtDecoder jwtDecoder, AuthorizationCheckService checks,
            UserDirectoryService directory, UserProfileService profiles, LogoutService logout,
            MfaRecoveryCompletionService mfaRecoveries, PasswordChangeService passwords, PageHiddenService pageHidden) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.checks = checks;
        this.directory = directory;
        this.profiles = profiles;
        this.logout = logout;
        this.mfaRecoveries = mfaRecoveries;
        this.passwords = passwords;
        this.pageHidden = pageHidden;
    }

    @BeforeEach
    void signedInAsAgent() {
        agent = HumanCaller.signIn(jwtDecoder, checks, Role.AGENT);
    }

    private static CrmUser self() {
        CrmUser user = CrmUser.invite(HumanCaller.USER_ID, "Ada", "Lovelace", "ada@example.test", Role.AGENT,
                HumanCaller.NOW.minusSeconds(7200));
        user.activate(HumanCaller.SESSION.subject(), HumanCaller.NOW.minusSeconds(3600));
        return user;
    }

    @Test
    void theOwnProfileIsTheSignedInUser() {
        CrmUser self = self();
        when(directory.viewOwnProfile(agent)).thenReturn(self);

        assertThat(mvc.get().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo(self.id().toString());
    }

    @Test
    void anOwnNameEditPassesTheActorNamesAndKeyThrough() {
        CrmUser self = self();
        when(profiles.renameOwn(eq(agent), eq(new UserName("Grace", "Hopper")), eq("key-1"), any(CorrelationId.class)))
                .thenReturn(self);

        assertThat(mvc.patch().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                        .header("Idempotency-Key", "key-1").contentType(MediaType.APPLICATION_JSON).content(NAME))
                .hasStatusOk().bodyJson().extractingPath("$.id").isEqualTo(self.id().toString());
    }

    @Test
    void anOwnNameEditCannotCarryRoleEmailOrStatus() {
        for (String field : new String[] {"\"role\":\"ADMIN\"", "\"email\":\"x@example.test\"", "\"status\":\"ACTIVE\""}) {
            assertThat(mvc.patch().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                            .header("Idempotency-Key", "key-1").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"firstName\":\"Grace\",\"lastName\":\"Hopper\"," + field + "}"))
                    .as(field)
                    .hasStatus(400);
        }
        verifyNoInteractions(profiles);
    }

    @Test
    void anOwnNameEditWithoutAnIdempotencyKeyIsABadRequest() {
        assertThat(mvc.patch().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content(NAME))
                .hasStatus(400);
        verifyNoInteractions(profiles);
    }

    @Test
    void aBlankNameIsRejectedWithTheOffendingFieldNamed() {
        var response = assertThat(mvc.patch().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                        .header("Idempotency-Key", "key-1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"\",\"lastName\":\"  \"}"));

        response.hasStatus(400).bodyJson().extractingPath("$.code").isEqualTo("validation-error");
        response.bodyJson().extractingPath("$.detail").asString()
                .isEqualTo("firstName: must not be blank; lastName: must not be blank");
        verifyNoInteractions(profiles);
    }

    @Test
    void anOverlongIdempotencyKeyNamesTheParameterWithoutItsValue() {
        String key = "k".repeat(200);
        var response = assertThat(mvc.patch().uri("/api/v1/me").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(NAME));

        response.hasStatus(400).bodyJson().extractingPath("$.detail").asString().isEqualTo("invalid: idempotencyKey");
        verifyNoInteractions(profiles);
    }

    @Test
    void logoutUsesTheTokenSessionIdentityAndReturnsNoContent() {
        assertThat(mvc.post().uri("/api/v1/me/logout").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                        .header("Idempotency-Key", "key-1"))
                .hasStatus(204);

        verify(logout).logout(eq(HumanCaller.SESSION), any(CorrelationId.class));
    }

    @Test
    void pageHiddenUsesTheTokenSessionIdentityBypassesTheEntryCheckAndReturnsNoContent() {
        clearInvocations(checks);

        assertThat(mvc.post().uri("/api/v1/me/session/page-hidden").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatus(204);

        verify(pageHidden).markPageHidden(HumanCaller.SESSION);
        // Not the entry check: it would establish or extend the session and clear the very mark.
        verifyNoInteractions(checks);
    }

    @Test
    void pageHiddenIsNoContentEvenWhenNoValidSessionWasMarked() {
        when(pageHidden.markPageHidden(HumanCaller.SESSION)).thenReturn(false);

        assertThat(mvc.post().uri("/api/v1/me/session/page-hidden").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatus(204);
    }

    @Test
    void pageHiddenNeedsABearerToken() {
        assertThat(mvc.post().uri("/api/v1/me/session/page-hidden")).hasStatus(401);
        verifyNoInteractions(pageHidden);
    }

    @Test
    void passwordChangeRunsBehindTheEntryCheckAndUsesTheActorSession() {
        assertThat(mvc.post().uri("/api/v1/me/password-changes").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"newPassword\":\"replacement-password\"}"))
                .hasStatus(204);

        verify(passwords).change(eq(HumanCaller.SESSION), eq("replacement-password"), any(CorrelationId.class));
    }

    @Test
    void mfaRecoveryCompletionUsesOnlyTheAuthenticatedTokenIdentity() {
        assertThat(mvc.post().uri("/api/v1/me/mfa-recovery-completions")
                        .header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatus(204);

        verify(mfaRecoveries).complete(eq(HumanCaller.SESSION), any(CorrelationId.class));
    }

    @Test
    void theOwnProfileRouteAcceptsNoUserId() {
        assertThat(mvc.get().uri("/api/v1/me/" + UUID.randomUUID()).header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .satisfies(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(200));
        verifyNoInteractions(directory);
    }
}
