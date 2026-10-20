package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountService;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.client.ClientForbiddenException;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.security.CurrentSessionRejectedException;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityConfig;
import com.scrooge.crm.clientmanagement.infrastructure.security.SecurityProblemHandler;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * Security tests for the consolidated Account API. Proves every protected Account request obtains
 * a fresh User Management authorization decision (no positive caching), and that live authorization denials,
 * disabled-user, expired-session, and dependency-unavailable paths fail closed with the same
 * indistinguishable responses as absence.
 */
@WebMvcTest(AccountController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class AccountControllerSecurityTest {

    private static final Instant NOW = Instant.parse("2026-10-09T00:00:00Z");
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    @MockitoBean
    JwtDecoder jwtDecoder;

    @MockitoBean
    ClientOperationAuthorizationService liveAuthorization;

    @MockitoBean
    TransactionReadAuditRecorder transactionReadAudit;

    @MockitoBean
    AccountService accountService;

    private final MockMvcTester mvc;

    @Autowired
    AccountControllerSecurityTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @BeforeEach
    void activeAgentIsAuthorized() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean())).thenReturn(actor());
        when(accountService.list(any(), any(), any(), any()))
            .thenReturn(new PageImpl<>(List.of(account()), PageRequest.of(0, 20), 1));
    }

    @Test
    void eachSequentialAccountRequestMakesAFreshAuthorizationCall() {
        var first = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(authentication(identityAuthentication()))
            .exchange();
        var second = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(first).hasStatus(HttpStatus.OK);
        assertThat(second).hasStatus(HttpStatus.OK);
        verify(liveAuthorization, times(2)).authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean());
    }

    @Test
    void everyProtectedAccountRouteMakesAFreshAuthorizationCall() {
        when(accountService.get(any(), any(), any())).thenReturn(account());
        when(accountService.create(any(), any(), any(), any())).thenReturn(account());

        var list = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(authentication(identityAuthentication())).exchange();
        var get = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .with(authentication(identityAuthentication())).exchange();
        var open = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "sec-open")
            .contentType(MediaType.APPLICATION_JSON).content(validCreateJson())
            .with(authentication(identityAuthentication())).exchange();
        var delete = mvc.delete().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .header("Idempotency-Key", "sec-del")
            .with(authentication(identityAuthentication())).exchange();

        assertThat(list).hasStatus(HttpStatus.OK);
        assertThat(get).hasStatus(HttpStatus.OK);
        assertThat(open).hasStatus(HttpStatus.CREATED);
        assertThat(delete).hasStatus(HttpStatus.NO_CONTENT);
        // A fresh decision is obtained once per protected Account request across all four routes.
        verify(liveAuthorization, times(4)).authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean());
    }

    @Test
    void anotherAgentFailsClosedAsNotFoundOnEveryAccountRoute() {
        // The live decision grants an active Agent; ownership is then enforced locally, which is
        // where a non-owner is rejected (indistinguishably from an absent client).
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean())).thenReturn(actor());
        when(accountService.list(any(), any(), any(), any()))
            .thenThrow(new com.scrooge.crm.clientmanagement.domain.client.ClientNotFoundException());
        when(accountService.get(any(), any(), any()))
            .thenThrow(new com.scrooge.crm.clientmanagement.domain.client.ClientNotFoundException());
        when(accountService.create(any(), any(), any(), any()))
            .thenThrow(new com.scrooge.crm.clientmanagement.domain.client.ClientNotFoundException());
        org.mockito.Mockito.doThrow(new com.scrooge.crm.clientmanagement.domain.client.ClientNotFoundException())
            .when(accountService).delete(any(), any(), any(), any());

        assertThat(mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(authentication(identityAuthentication())).exchange()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .with(authentication(identityAuthentication())).exchange()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "other-agent")
            .contentType(MediaType.APPLICATION_JSON).content(validCreateJson())
            .with(authentication(identityAuthentication())).exchange()).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(mvc.delete().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .header("Idempotency-Key", "other-agent-delete")
            .with(authentication(identityAuthentication())).exchange()).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void listAuthorizationDenialFailsClosedAsForbidden() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new ClientForbiddenException());

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("operation-forbidden");
    }

    @Test
    void detailAuthorizationDenialFailsClosedAsForbidden() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new ClientForbiddenException());

        var result = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .with(authentication(readIdentityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("operation-forbidden");
    }

    @Test
    void disabledUserFailsClosedAsForbidden() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new ClientForbiddenException());

        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("operation-forbidden");
    }

    @Test
    void expiredSessionFailsClosedAsUnauthorized() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new CurrentSessionRejectedException());

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("session-not-authorized");
    }

    @Test
    void userManagementUnavailabilityFailsClosedAsServiceUnavailable() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean()))
            .thenThrow(new DependencyUnavailableException("User Management"));

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("dependency-unavailable");
    }

    @Test
    void crossEntityCallerFailsClosedIndistinguishablyFromAbsence() {
        // The client belongs to another legal entity; local authorization denies it. The caller
        // must not be able to distinguish this from an absent client.
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean())).thenReturn(actor());
        when(accountService.list(any(), any(), any(), any()))
            .thenThrow(com.scrooge.crm.clientmanagement.domain.account.AccountException.clientNotFound());

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(authentication(identityAuthentication()))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
    }

    private static String validCreateJson() {
        return """
            {"clientId":"f47ac10b-58cc-4372-a567-0e02b2c3d479","accountType":"Savings",
             "accountStatus":"Active","openingDate":"2026-09-12","initialDeposit":1250.5000,
             "currency":"SGD","branchId":"SG-CBD-01"}
            """;
    }

    private static Account account() {
        return new Account(ACCOUNT_ID, CLIENT_ID, LEGAL_ENTITY_ID, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("1250.5000"), "SGD", "SG-CBD-01", NOW);
    }

    private static Actor actor() {
        return new Actor("agent-123", "refresh-family-123", Instant.parse("2026-10-08T05:59:00Z"),
            "test-frontend-client", Set.of("accounts.read", "accounts.write"), AGENT_USER_ID, LEGAL_ENTITY_ID);
    }

    private static UsernamePasswordAuthenticationToken identityAuthentication() {
        return new UsernamePasswordAuthenticationToken(
            new AccessTokenIdentity("agent-123", "refresh-family-123",
                Instant.parse("2026-10-08T05:59:00Z"), "test-frontend-client",
                Set.of("accounts.read", "accounts.write")),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_accounts.read"),
                new SimpleGrantedAuthority("SCOPE_accounts.write")));
    }

    private static UsernamePasswordAuthenticationToken readIdentityAuthentication() {
        return new UsernamePasswordAuthenticationToken(
            new AccessTokenIdentity("agent-123", "refresh-family-123",
                Instant.parse("2026-10-08T05:59:00Z"), "test-frontend-client",
                Set.of("accounts.read")),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_accounts.read")));
    }
}
