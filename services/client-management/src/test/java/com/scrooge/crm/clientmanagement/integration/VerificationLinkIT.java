package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.client.Nric;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Sending a client an identity verification link, through either route (/verify is the brief's name for
 * it): the token, the pending status, the email and a
 * VERIFICATION_LINK_SENT audit event commit together, and the audit names neither the token nor the
 * client's address.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class VerificationLinkIT {

    private static final UUID AGENT_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final String WRITE = "client-management/clients.write";

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void signIn() {
        when(authorizationPort.check(any(AuthorizationCheck.class))).thenReturn(new AuthorizationDecision(true,
            AGENT_ID, UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/clients/{id}/verification-link", "/api/v1/clients/{id}/verify"})
    void sendingALinkIsAudited(String path) throws Exception {
        String email = "link-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com";
        UUID clientId = createClient(email);

        MvcTestResult sent = send(path, clientId, "corr-link-1");

        assertThat(sent).hasStatusOk();
        String token = sent.getResponse().getContentAsString()
            .replaceAll("(?s).*\"token\"\\s*:\\s*\"([^\"]+)\".*", "$1");
        assertThat(jdbc.queryForObject("SELECT verification_status FROM client WHERE client_id = ?", String.class,
            clientId)).isEqualTo("PENDING_SUBMISSION");
        var audit = jdbc.queryForMap("""
            SELECT e.event_id, e.actor_id, e.correlation_id, e.outcome, e.encrypted_change_data
            FROM audit_event e WHERE e.client_id = ? AND e.action = 'VERIFICATION_LINK_SENT'""", clientId);
        assertThat(audit).containsEntry("actor_id", AGENT_ID.toString())
            .containsEntry("correlation_id", "corr-link-1")
            .containsEntry("outcome", "SUCCESS");
        assertThat(new String((byte[]) audit.get("encrypted_change_data"))).doesNotContain(token, email);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_outbox WHERE event_id = ?", Integer.class,
            audit.get("event_id"))).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/clients/{id}/verification-link", "/api/v1/clients/{id}/verify"})
    void anotherAgentsClientGetsNoLinkAndNoAudit(String path) throws Exception {
        UUID clientId = createClient("other-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com");
        when(authorizationPort.check(any(AuthorizationCheck.class))).thenReturn(new AuthorizationDecision(true,
            UUID.randomUUID(), UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.now()));

        assertThat(send(path, clientId, "corr-link-2"))
            .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject(
            "SELECT COUNT(*) FROM audit_event WHERE client_id = ? AND action = 'VERIFICATION_LINK_SENT'",
            Integer.class, clientId)).isZero();
    }

    private MvcTestResult send(String path, UUID clientId, String correlationId) {
        return mvc.post().uri(path, clientId)
            .header(CorrelationIdFilter.HEADER, correlationId)
            .with(auth("agent-user", WRITE))
            .exchange();
    }

    private UUID createClient(String email) throws Exception {
        String phone = "+659" + String.format("%07d", (int) (Math.random() * 10_000_000));
        String nric = uniqueNric();
        var created = mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"firstName": "Jane", "lastName": "Tan", "dateOfBirth": "1990-01-15", "gender": "Female",
                 "email": "%s", "phoneNumber": "%s", "address": "10 Marina Boulevard", "city": "Singapore",
                 "state": "Singapore", "country": "Singapore", "postalCode": "018983", "nric": "%s"}
                """.formatted(email, phone, nric))
            .header("X-CRM-User-Initiated", "true")
            .with(auth("agent-user", WRITE))
            .exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(created.getResponse().getContentAsString()
            .replaceAll("(?s).*\"clientId\"\\s*:\\s*\"([0-9a-f-]{36})\".*", "$1"));
    }

    /** A valid NRIC no other test is likely to hold: a random number with its check letter. */
    private static String uniqueNric() {
        String digits = String.format("%07d", (int) (Math.random() * 10_000_000));
        for (char letter = 'A'; letter <= 'Z'; letter++) {
            if (Nric.isValid("S" + digits + letter)) {
                return "S" + digits + letter;
            }
        }
        throw new IllegalStateException("no check letter");
    }

    private static RequestPostProcessor auth(String subject, String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity(subject, "jti-" + subject, Instant.parse("2026-09-18T06:00:00Z"),
                "test-frontend-client", Set.of(scope)),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + scope))
        ));
    }
}
