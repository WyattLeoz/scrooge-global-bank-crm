package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountService;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * MVC/contract tests for the consolidated Account API. Proves the frozen status codes, pagination,
 * required {@code Idempotency-Key}, {@code Location} header, and RFC 9457 problem details served
 * from Client Management.
 */
@WebMvcTest(AccountController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class AccountControllerTest {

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
    AccountControllerTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @BeforeEach
    void defaultActiveAgent() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean())).thenReturn(actor());
    }

    @Test
    void openAccountWithWriteScopeReturnsCreatedLocationAndBody() {
        when(accountService.create(any(), any(), any(), eq("open-1"))).thenReturn(account());

        var result = mvc.post().uri("/api/v1/accounts")
            .header(CorrelationIdFilter.HEADER, "req-account-open-1")
            .header("Idempotency-Key", "open-1")
            .header("X-CRM-User-Initiated", "true")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).hasHeader("Location", "/api/v1/accounts/" + ACCOUNT_ID);
        assertThat(result).bodyJson().extractingPath("$.accountId").asString().isEqualTo(ACCOUNT_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.clientId").asString().isEqualTo(CLIENT_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.accountType").asString().isEqualTo("Savings");
        assertThat(result).bodyJson().extractingPath("$.accountStatus").asString().isEqualTo("Active");
        assertThat(result).bodyJson().extractingPath("$.openingDate").asString().isEqualTo("2026-09-12");
        assertThat(result).bodyJson().extractingPath("$.currency").asString().isEqualTo("SGD");
        assertThat(result).bodyJson().extractingPath("$.branchId").asString().isEqualTo("SG-CBD-01");
        assertThat(result).bodyJson().extractingPath("$.recordVersion").asNumber().isEqualTo(0);
    }

    @Test
    void openAccountWithoutIdempotencyKeyReturnsBadRequest() {
        var result = mvc.post().uri("/api/v1/accounts")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).hasContentTypeCompatibleWith("application/problem+json");
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void openAccountWithBlankIdempotencyKeyReturnsBadRequest() {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "   ")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void openAccountWithOversizedIdempotencyKeyReturnsBadRequest() {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "x".repeat(129))
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void openAccountWithReadOnlyScopeReturnsForbidden() {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(accountReadToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void openAccountWithClientScopeOnlyReturnsForbidden() {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "client-management/clients.write")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void openAccountWithoutAuthenticationReturnsUnauthorized() {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).hasContentTypeCompatibleWith("application/problem+json");
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("authentication-required");
    }

    @Test
    void openAccountWithInvalidBodyReturnsValidationProblem() {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}")
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void openAccountWithNonSgdCurrencyReturnsValidationProblem() {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"clientId":"f47ac10b-58cc-4372-a567-0e02b2c3d479","accountType":"Savings",
                 "accountStatus":"Active","openingDate":"2026-09-12","initialDeposit":10.0000,
                 "currency":"USD","branchId":"SG-CBD-01"}
                """)
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @ParameterizedTest
    @CsvSource({"Current,Active", "savings,Active", "Savings,ACTIVE", "Savings,Closed"})
    void openAccountWithUnknownTypeOrStatusReturnsValidationProblem(String type, String status) {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"clientId":"f47ac10b-58cc-4372-a567-0e02b2c3d479","accountType":"%s",
                 "accountStatus":"%s","openingDate":"2026-09-12","initialDeposit":10.0000,
                 "currency":"SGD","branchId":"SG-CBD-01"}
                """.formatted(type, status))
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void openAccountWithTooManyFractionalDigitsReturnsValidationProblem() {
        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""
                {"clientId":"f47ac10b-58cc-4372-a567-0e02b2c3d479","accountType":"Savings",
                 "accountStatus":"Active","openingDate":"2026-09-12","initialDeposit":10.00001,
                 "currency":"SGD","branchId":"SG-CBD-01"}
                """)
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void openAccountIdempotencyConflictReturnsConflictProblem() {
        when(accountService.create(any(), any(), any(), any()))
            .thenThrow(DomainException.idempotencyConflict());

        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.CONFLICT);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-conflict");
    }

    @Test
    void openAccountForIneligibleClientReturnsNotFoundProblem() {
        when(accountService.create(any(), any(), any(), any()))
            .thenThrow(DomainException.accountClientNotFound());

        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
    }

    @Test
    void openAccountWhenDependencyUnavailableReturnsServiceUnavailable() {
        when(accountService.create(any(), any(), any(), any()))
            .thenThrow(new DependencyUnavailableException("User Management"));

        var result = mvc.post().uri("/api/v1/accounts")
            .header("Idempotency-Key", "open-1")
            .contentType(MediaType.APPLICATION_JSON)
            .content(validCreateJson())
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("dependency-unavailable");
    }

    @Test
    void getAccountWithReadScopeReturnsAccount() {
        when(accountService.get(eq(ACCOUNT_ID), any(), any())).thenReturn(account());

        var result = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .with(accountReadToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.accountId").asString().isEqualTo(ACCOUNT_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.branchId").asString().isEqualTo("SG-CBD-01");
    }

    @Test
    void getAccountWithWriteOnlyScopeReturnsForbidden() {
        var result = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    @Test
    void getAbsentOrInaccessibleAccountReturnsNotFoundProblem() {
        when(accountService.get(any(), any(), any())).thenThrow(DomainException.accountNotFound());

        var result = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .with(accountReadToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
    }

    @Test
    void getAccountWithMalformedUuidReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/accounts/not-a-uuid")
            .with(accountReadToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void listAccountsReturnsFlatPageShape() {
        when(accountService.list(eq(CLIENT_ID), any(), any(), any()))
            .thenReturn(new PageImpl<>(List.of(account()), PageRequest.of(0, 20), 1));

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(accountReadToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(result).bodyJson().extractingPath("$.items[0].accountId").asString().isEqualTo(ACCOUNT_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.page").asNumber().isEqualTo(0);
        assertThat(result).bodyJson().extractingPath("$.size").asNumber().isEqualTo(20);
        assertThat(result).bodyJson().extractingPath("$.totalElements").asNumber().isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.totalPages").asNumber().isEqualTo(1);
    }

    @Test
    void listAccountsDefaultPaginationIsZeroAndTwenty() {
        when(accountService.list(eq(CLIENT_ID), eq(PageRequest.of(0, 20)), any(), any()))
            .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 20), 0));

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(accountReadToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.page").asNumber().isEqualTo(0);
        assertThat(result).bodyJson().extractingPath("$.size").asNumber().isEqualTo(20);
    }

    @Test
    void listAccountsWithNegativePageReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts?page=-1")
            .with(accountReadToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void listAccountsWithZeroOrExcessiveSizeReturnsBadRequest() {
        var zero = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts?size=0")
            .with(accountReadToken())
            .exchange();
        var tooLarge = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts?size=101")
            .with(accountReadToken())
            .exchange();

        assertThat(zero).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(tooLarge).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listAccountsForInaccessibleClientReturnsNotFoundProblem() {
        when(accountService.list(any(), any(), any(), any())).thenThrow(DomainException.accountClientNotFound());

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/accounts")
            .with(accountReadToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
    }

    @Test
    void deleteAccountWithWriteScopeAndKeyReturnsNoContent() {
        var result = mvc.delete().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .header("Idempotency-Key", "del-1")
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NO_CONTENT);
    }

    @Test
    void deleteAccountWithoutIdempotencyKeyReturnsBadRequest() {
        var result = mvc.delete().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("invalid-request");
    }

    @Test
    void deleteAbsentAccountReturnsNotFoundProblem() {
        org.mockito.Mockito.doThrow(DomainException.accountNotFound())
            .when(accountService).delete(any(), any(), any(), any());

        var result = mvc.delete().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .header("Idempotency-Key", "del-1")
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
    }

    @Test
    void deleteAccountWhenDependencyUnavailableReturnsServiceUnavailable() {
        org.mockito.Mockito.doThrow(new DependencyUnavailableException("User Management"))
            .when(accountService).delete(any(), any(), any(), any());

        var result = mvc.delete().uri("/api/v1/accounts/" + ACCOUNT_ID)
            .header("Idempotency-Key", "del-1")
            .with(accountWriteToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("dependency-unavailable");
    }

    private static String validCreateJson() {
        return """
            {"clientId":"f47ac10b-58cc-4372-a567-0e02b2c3d479","accountType":"Savings",
             "accountStatus":"Active","openingDate":"2026-09-12","initialDeposit":1250.5000,
             "currency":"SGD","branchId":"SG-CBD-01"}
            """;
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor accountReadToken() {
        return jwt().jwt(token -> token
            .subject("agent-123")
            .claim("client_id", "test-frontend-client")
            .claim("scope", "accounts.read"));
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor accountWriteToken() {
        return jwt().jwt(token -> token
            .subject("agent-123")
            .claim("client_id", "test-frontend-client")
            .claim("scope", "accounts.write"));
    }

    private static Account account() {
        return new Account(ACCOUNT_ID, CLIENT_ID, LEGAL_ENTITY_ID, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("1250.5000"), "SGD", "SG-CBD-01", NOW);
    }

    private static Actor actor() {
        return new Actor("agent-123", "refresh-family-123", Instant.parse("2026-10-08T05:59:00Z"),
            "test-frontend-client", Set.of("accounts.read"), AGENT_USER_ID, LEGAL_ENTITY_ID);
    }
}
