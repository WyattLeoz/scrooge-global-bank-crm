package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.security.CurrentSessionRejectedException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionInaccessibleException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageResult;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionQueryService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionStatus;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionType;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Security tests for the transaction read API. Proves every protected request obtains a fresh User
 * Management decision (no positive caching), and that disabled-user,
 * expired-session, dependency-unavailable, and cross-entity paths fail closed with the same
 * indistinguishable responses as absence.
 */
@WebMvcTest(TransactionController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class TransactionControllerSecurityTest {

    private static final Instant NOW = Instant.parse("2026-10-09T00:00:00Z");
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TRANSACTION_ID = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    ClientOperationAuthorizationService liveAuthorization;

    @MockitoBean
    TransactionQueryService transactionQuery;

    @MockitoBean
    TransactionReadAuditRecorder transactionReadAudit;

    private final MockMvcTester mvc;

    @Autowired
    TransactionControllerSecurityTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @BeforeEach
    void activeAgentIsAuthorized() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean())).thenReturn(actor());
        when(transactionQuery.listClientTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenReturn(pageOf());
        when(transactionQuery.listAccountTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenReturn(pageOf());
        when(transactionQuery.getTransaction(any(), any(), any())).thenReturn(transaction());
    }

    @Test
    void sequentialRequestsMakeFreshAuthorizationCalls() {
        var first = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(identityAuthentication()).exchange();
        var second = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(identityAuthentication()).exchange();

        assertThat(first).hasStatus(HttpStatus.OK);
        assertThat(second).hasStatus(HttpStatus.OK);
        verify(liveAuthorization, times(2)).authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean());
    }

    @Test
    void everyTransactionReadRouteMakesAFreshAuthorizationCall() {
        var clientList = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(identityAuthentication()).exchange();
        var accountList = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID + "/transactions")
            .with(identityAuthentication()).exchange();
        var detail = mvc.get().uri("/api/v1/transactions/" + TRANSACTION_ID)
            .with(identityAuthentication()).exchange();

        assertThat(clientList).hasStatus(HttpStatus.OK);
        assertThat(accountList).hasStatus(HttpStatus.OK);
        assertThat(detail).hasStatus(HttpStatus.OK);
        verify(liveAuthorization, times(3)).authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean());
    }

    @Test
    void listAuthorizationDenialFailsClosedAsForbidden() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new ClientForbiddenException());

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(identityAuthentication()).exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("operation-forbidden");
    }

    @Test
    void detailAuthorizationDenialFailsClosedAsForbidden() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new ClientForbiddenException());

        var result = mvc.get().uri("/api/v1/transactions/" + TRANSACTION_ID)
            .with(identityAuthentication()).exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("operation-forbidden");
    }

    @Test
    void expiredSessionFailsClosedAsUnauthorized() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new CurrentSessionRejectedException());

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(identityAuthentication()).exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("session-not-authorized");
    }

    @Test
    void userManagementUnavailabilityFailsClosedAsServiceUnavailable() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new DependencyUnavailableException("User Management"));

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(identityAuthentication()).exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("dependency-unavailable");
    }

    @Test
    void anotherAgentFailsClosedIndistinguishablyFromAbsenceOnEveryRoute() {
        when(transactionQuery.listClientTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenThrow(new TransactionInaccessibleException());
        when(transactionQuery.listAccountTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenThrow(new TransactionInaccessibleException());
        when(transactionQuery.getTransaction(any(), any(), any()))
            .thenThrow(new TransactionInaccessibleException());

        var clientList = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(identityAuthentication()).exchange();
        var accountList = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID + "/transactions")
            .with(identityAuthentication()).exchange();
        var detail = mvc.get().uri("/api/v1/transactions/" + TRANSACTION_ID)
            .with(identityAuthentication()).exchange();

        assertThat(clientList).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(accountList).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(detail).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(clientList).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(detail).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
    }

    private static TransactionPageResult pageOf() {
        return new TransactionPageResult(List.of(transaction()), 0, 50, 1, 1, false, false);
    }

    private static BankTransaction transaction() {
        return BankTransaction.create("CORE_BANKING_SIMULATOR", "SIM-2026-000123", CLIENT_ID, ACCOUNT_ID,
            LEGAL_ENTITY_ID, TransactionType.DEPOSIT, new BigDecimal("1250.5000"), "SGD", NOW.minusSeconds(120),
            TransactionStatus.COMPLETED, NOW.minusSeconds(60), NOW);
    }

    private static com.scrooge.crm.clientmanagement.domain.security.Actor actor() {
        return new com.scrooge.crm.clientmanagement.domain.security.Actor("agent-123", "refresh-family-123",
            Instant.parse("2026-10-08T05:59:00Z"), "test-frontend-client",
            Set.of("client-management/clients.read"), AGENT_USER_ID, LEGAL_ENTITY_ID);
    }

    private static RequestPostProcessor identityAuthentication() {
        return authentication(new UsernamePasswordAuthenticationToken(
            new AccessTokenIdentity("agent-123", "refresh-family-123",
                Instant.parse("2026-10-08T05:59:00Z"), "test-frontend-client",
                Set.of("client-management/clients.read")),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_client-management/clients.read"))));
    }
}
