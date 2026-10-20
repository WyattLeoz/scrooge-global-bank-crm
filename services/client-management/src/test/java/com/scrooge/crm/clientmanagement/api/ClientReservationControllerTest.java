package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.client.ClientConflictException;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycleReservation;
import com.scrooge.crm.clientmanagement.domain.client.ClientNotFoundException;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.client.ClientReservationService;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

@WebMvcTest(ClientReservationController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class ClientReservationControllerTest {

    private static final Instant NOW = Instant.parse("2026-09-19T03:00:00Z");
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final UUID RESERVATION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String AGENT_ID = "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1";
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final String IDEMPOTENCY_KEY = "idem-key-12345";

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    ClientOperationAuthorizationService liveAuthorization;

    @MockitoBean
    TransactionReadAuditRecorder transactionReadAudit;

    @MockitoBean
    ClientReservationService reservationService;

    private final MockMvcTester mvc;

    @Autowired
    ClientReservationControllerTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @Test
    void acquireReservation_unauthenticated_returns401() {
        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", IDEMPOTENCY_KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content(validAcquireJson())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/authentication-required");
    }

    @Test
    void acquireReservation_insufficientScope_returns403() {
        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", IDEMPOTENCY_KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content(validAcquireJson())
            .with(jwt().jwt(token -> token
                .subject("agent-user")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/insufficient-scope");
    }

    @Test
    void acquireReservation_missingIdempotencyKey_returns400() {
        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validAcquireJson())
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void acquireReservation_malformedBody_returns400() {
        String invalidJson = """
            {
              "clientId": "not-a-uuid",
              "requestingActorId": "",
              "legalEntityId": "",
              "leaseDurationSeconds": 100
            }
            """;

        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", IDEMPOTENCY_KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content(invalidJson)
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/malformed-request");
    }

    @Test
    void acquireReservation_success_returns201WithZeroPii() throws Exception {
        ClientLifecycleReservation reservation = new ClientLifecycleReservation(
            RESERVATION_ID,
            CLIENT_ID,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            IDEMPOTENCY_KEY,
            30,
            NOW
        );

        when(reservationService.acquireReservation(
            eq(CLIENT_ID), eq(AGENT_ID), eq(LEGAL_ENTITY_ID), anyInt(), eq(IDEMPOTENCY_KEY)
        )).thenReturn(reservation);

        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", IDEMPOTENCY_KEY)
            .header(CorrelationIdFilter.HEADER, "corr-res-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validAcquireJson())
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result.getResponse().getHeader("Location"))
            .isEqualTo("/internal/v1/client-lifecycle-reservations/" + RESERVATION_ID);
        assertThat(result).bodyJson().extractingPath("$.reservationId").asString().isEqualTo(RESERVATION_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(CLIENT_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.legalEntityId").asString().isEqualTo(LEGAL_ENTITY_ID);
        assertThat(result).bodyJson().extractingPath("$.status").asString().isEqualTo("ACQUIRED");
        assertThat(result).bodyJson().extractingPath("$.createdAt").asString().isEqualTo("2026-09-19T03:00:00Z");
        assertThat(result).bodyJson().extractingPath("$.expiresAt").asString().isEqualTo("2026-09-19T03:00:30Z");

        // Strict Zero PII assertion
        String content = result.getResponse().getContentAsString();
        assertThat(content).doesNotContain("firstName");
        assertThat(content).doesNotContain("lastName");
        assertThat(content).doesNotContain("email");
        assertThat(content).doesNotContain("phone");
        assertThat(content).doesNotContain("address");
    }

    @Test
    void acquireReservation_clientConflict_returns409() {
        when(reservationService.acquireReservation(
            eq(CLIENT_ID), eq(AGENT_ID), eq(LEGAL_ENTITY_ID), anyInt(), eq(IDEMPOTENCY_KEY)
        )).thenThrow(new ClientConflictException("Client is not ACTIVE"));

        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations")
            .header("Idempotency-Key", IDEMPOTENCY_KEY)
            .contentType(MediaType.APPLICATION_JSON)
            .content(validAcquireJson())
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/resource-conflict");
        assertThat(result).bodyJson().extractingPath("$.detail").asString()
            .isEqualTo("Client is not ACTIVE");
    }

    @Test
    void commitReservation_success_returns200() {
        ClientLifecycleReservation committed = new ClientLifecycleReservation(
            RESERVATION_ID,
            CLIENT_ID,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            IDEMPOTENCY_KEY,
            30,
            NOW
        );
        committed.commit(NOW.plusSeconds(5));

        when(reservationService.commitReservation(RESERVATION_ID)).thenReturn(committed);

        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations/{id}/commit", RESERVATION_ID)
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.reservationId").asString().isEqualTo(RESERVATION_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.status").asString().isEqualTo("COMMITTED");
    }

    @Test
    void commitReservation_notFound_returns404() {
        when(reservationService.commitReservation(RESERVATION_ID))
            .thenThrow(new ClientNotFoundException("Reservation not found: " + RESERVATION_ID));

        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations/{id}/commit", RESERVATION_ID)
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/client-not-found");
    }

    @Test
    void commitReservation_releasedConflict_returns409() {
        when(reservationService.commitReservation(RESERVATION_ID))
            .thenThrow(new ClientConflictException("Reservation already released"));

        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations/{id}/commit", RESERVATION_ID)
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.type").asString()
            .isEqualTo("https://api.scrooge.example/problems/resource-conflict");
    }

    @Test
    void releaseReservation_success_returns200() {
        ClientLifecycleReservation released = new ClientLifecycleReservation(
            RESERVATION_ID,
            CLIENT_ID,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            IDEMPOTENCY_KEY,
            30,
            NOW
        );
        released.release("ACCOUNT_CREATION_FAILED", NOW.plusSeconds(10));

        when(reservationService.releaseReservation(RESERVATION_ID, "ACCOUNT_CREATION_FAILED")).thenReturn(released);

        String releaseJson = """
            {
              "reason": "ACCOUNT_CREATION_FAILED"
            }
            """;

        var result = mvc.post().uri("/internal/v1/client-lifecycle-reservations/{id}/release", RESERVATION_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .content(releaseJson)
            .with(machineJwt())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.reservationId").asString().isEqualTo(RESERVATION_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.status").asString().isEqualTo("RELEASED");
    }

    private static RequestPostProcessor machineJwt() {
        return jwt().jwt(token -> token
            .subject("account-management-m2m")
            .claim("client_id", "test-account-service-client")
            .claim("scope", "client-management/internal.access"));
    }

    private static String validAcquireJson() {
        return """
            {
              "clientId": "%s",
              "requestingActorId": "%s",
              "legalEntityId": "%s",
              "leaseDurationSeconds": 30
            }
            """.formatted(CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID);
    }
}
