package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.Actor;
import com.scrooge.crm.usermanagement.domain.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.CorrelationId;
import com.scrooge.crm.usermanagement.domain.CrmUser;
import com.scrooge.crm.usermanagement.domain.OperationNotPermittedException;
import com.scrooge.crm.usermanagement.domain.Role;
import com.scrooge.crm.usermanagement.domain.UserDeletedException;
import com.scrooge.crm.usermanagement.domain.UserDirectoryService;
import com.scrooge.crm.usermanagement.domain.UserName;
import com.scrooge.crm.usermanagement.domain.UserNotFoundException;
import com.scrooge.crm.usermanagement.domain.UserOperation;
import com.scrooge.crm.usermanagement.domain.UserProfileService;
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
 * Transport for the directory and administrative name edits: routing, binding, validation,
 * status mapping and what a response may never contain.
 *
 * <p><b>The domain services are Mockito mocks.</b> Permission decisions belong to
 * {@code UserPermissionPolicyTest} and the services' own tests; this proves that a refusal reaches
 * the caller with the right status and that the controller passes the entry-check Actor through
 * untouched.
 */
@WebMvcTest({UserController.class, CurrentUserController.class})
@Import(SecurityConfig.class)
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class, UserDirectoryService.class, UserProfileService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class UserControllerTest {

    private static final String NAME = "{\"firstName\":\"Grace\",\"lastName\":\"Hopper\"}";

    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final AuthorizationCheckService checks;
    private final UserDirectoryService directory;
    private final UserProfileService profiles;
    private Actor admin;

    UserControllerTest(MockMvcTester mvc, JwtDecoder jwtDecoder, AuthorizationCheckService checks,
            UserDirectoryService directory, UserProfileService profiles) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.checks = checks;
        this.directory = directory;
        this.profiles = profiles;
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
}
