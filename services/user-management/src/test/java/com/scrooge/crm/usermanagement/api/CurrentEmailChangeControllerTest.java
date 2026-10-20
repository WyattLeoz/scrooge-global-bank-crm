package com.scrooge.crm.usermanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.usermanagement.domain.authorization.Actor;
import com.scrooge.crm.usermanagement.domain.authorization.AuthorizationCheckService;
import com.scrooge.crm.usermanagement.domain.emailchange.CurrentEmailChangeService;
import com.scrooge.crm.usermanagement.domain.emailchange.EmailChangeRequest;
import com.scrooge.crm.usermanagement.domain.user.Role;
import com.scrooge.crm.usermanagement.infrastructure.security.SecurityConfig;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(CurrentEmailChangeController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {AuthorizationCheckService.class, JwtDecoder.class, CurrentEmailChangeService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class CurrentEmailChangeControllerTest {
    private final MockMvcTester mvc;
    private final JwtDecoder jwtDecoder;
    private final AuthorizationCheckService checks;
    private final CurrentEmailChangeService requests;
    private Actor agent;

    CurrentEmailChangeControllerTest(MockMvcTester mvc, JwtDecoder jwtDecoder, AuthorizationCheckService checks,
            CurrentEmailChangeService requests) {
        this.mvc = mvc;
        this.jwtDecoder = jwtDecoder;
        this.checks = checks;
        this.requests = requests;
    }

    @BeforeEach
    void signIn() {
        agent = HumanCaller.signIn(jwtDecoder, checks, Role.AGENT);
    }

    @Test
    void readsOnlyTheTokenIdentifiedAccountAndNeverReturnsTheCodeHash() {
        EmailChangeRequest request = EmailChangeRequest.pending(UUID.randomUUID(), agent.userId(), UUID.randomUUID(),
                "new@example.test", "synthetic-hash".getBytes(), Instant.parse("2099-01-01T00:00:00Z"), HumanCaller.NOW, null);
        when(requests.current(agent)).thenReturn(Optional.of(request));
        var response = mvc.get().uri("/api/v1/me/email-change-request?userId=" + UUID.randomUUID())
                .header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER).exchange();
        assertThat(response).hasStatusOk().bodyJson().extractingPath("$.request.proposedEmail").isEqualTo("new@example.test");
        assertThat(response).bodyText().doesNotContain("synthetic-hash", "verificationCodeHash", "initiatedByUserId");
        verify(requests).current(agent);
    }

    @Test
    void noPendingRequestIsAnExplicitNullRatherThanAnotherUsersRequest() {
        when(requests.current(agent)).thenReturn(Optional.empty());
        assertThat(mvc.get().uri("/api/v1/me/email-change-request").header(HttpHeaders.AUTHORIZATION, HumanCaller.BEARER))
                .hasStatusOk().bodyJson().extractingPath("$.request").isNull();
    }

    @Test
    void anonymousCallersCannotReadRequests() {
        assertThat(mvc.get().uri("/api/v1/me/email-change-request")).hasStatus(401);
    }
}
