package com.scrooge.crm.meetingcopilot.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.meetingcopilot.api.MeetingController;
import com.scrooge.crm.meetingcopilot.domain.conversation.ChatLifecycleService;
import com.scrooge.crm.meetingcopilot.domain.generation.DocumentPromotionService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingAccessService;
import com.scrooge.crm.meetingcopilot.domain.meeting.MeetingPreparationService;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestConstructor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * The filter chain end to end over one real controller: a Cognito bearer token
 * is the only way in, and the calling Agent is the token's subject. (Token
 * <em>validation</em> - issuer, client, token type - is
 * {@link CognitoAccessTokenValidatorTest}; here the {@code jwt()} post-processor
 * stands in for an already-validated token.)
 */
@WebMvcTest(MeetingController.class)
@Import(SecurityConfig.class)
@MockitoBean(types = {
    Clock.class, MeetingAccessService.class, DocumentPromotionService.class, ChatLifecycleService.class, MeetingPreparationService.class})
@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class SecurityConfigTest {

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private com.scrooge.crm.meetingcopilot.infrastructure.security.StaffReadGuard staffReadGuard;

    private static final UUID AGENT_ID = UUID.randomUUID();

    private final MockMvcTester mvc;
    private final Clock clock;
    private final MeetingAccessService meetingAccess;

    SecurityConfigTest(MockMvcTester mvc, Clock clock, MeetingAccessService meetingAccess) {
        this.mvc = mvc;
        this.clock = clock;
        this.meetingAccess = meetingAccess;
    }

    @Test
    void aBearerTokenIdentifiesTheCallingAgentByItsSubject() {
        when(clock.instant()).thenReturn(java.time.Instant.parse("2026-01-15T09:00:00Z"));
        when(meetingAccess.upcomingFor(eq(AGENT_ID), any())).thenReturn(List.of());

        assertThat(mvc.get().uri("/api/v1/meetings").with(jwt().jwt(token -> token.subject(AGENT_ID.toString()))))
                .hasStatusOk();

        verify(meetingAccess).upcomingFor(eq(AGENT_ID), any());
    }

    @Test
    void aRequestWithoutATokenIsRejected() {
        assertThat(mvc.get().uri("/api/v1/meetings")).hasStatus(401);
    }

    @Test
    void theOldDevBasicAuthNoLongerGetsAnyoneIn() {
        // The previous dev provider accepted any username as the Agent and never checked the password.
        String basic = Base64.getEncoder().encodeToString((AGENT_ID + ":anything").getBytes(StandardCharsets.UTF_8));

        assertThat(mvc.get().uri("/api/v1/meetings").header("Authorization", "Basic " + basic)).hasStatus(401);
    }

    @Test
    void theConnectorCallbackIsTheOnlyApiRouteThatIsOpenWithoutAToken() {
        // ALLOW: a provider's redirect carries no bearer token. No controller in this slice maps the path, so the
        // app answers with whatever its fallback is - what matters is that security did NOT turn it away
        // (ConnectorControllerTest proves what the real callback then does).
        for (String family : new String[] {"google"}) {
            int status = mvc.get().uri("/api/v1/connectors/" + family + "/callback?code=c&state=s").exchange().getResponse().getStatus();
            assertThat(status).as(family + " callback").isNotIn(401, 403);
        }

        // DENY: everything else under the same path still needs a token...
        assertThat(mvc.get().uri("/api/v1/connectors")).hasStatus(401);
        assertThat(mvc.post().uri("/api/v1/connectors/gmail/connect")).hasStatus(401);
        assertThat(mvc.post().uri("/api/v1/connectors/gmail/disconnect")).hasStatus(401);
        // ...the opening is GET only...
        assertThat(mvc.post().uri("/api/v1/connectors/google/callback")).hasStatus(401);
        // ...and exactly one path segment wide, so it cannot be widened by adding segments.
        assertThat(mvc.get().uri("/api/v1/connectors/google/extra/callback")).hasStatus(401);
        assertThat(mvc.get().uri("/api/v1/connectors/google/callback/extra")).hasStatus(401);
    }

    @Test
    void thePreviousStaticConsoleIsNotServedToAnonymousCallers() {
        assertThat(mvc.get().uri("/")).hasStatus(401);
        assertThat(mvc.get().uri("/copilot/app.js")).hasStatus(401);
    }
}
