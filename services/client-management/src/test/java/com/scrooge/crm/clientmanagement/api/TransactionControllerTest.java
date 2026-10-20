package com.scrooge.crm.clientmanagement.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import com.scrooge.crm.clientmanagement.api.error.GlobalExceptionHandler;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.transaction.BankTransaction;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionFilter;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionInaccessibleException;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionPageResult;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionQueryService;
import com.scrooge.crm.clientmanagement.domain.audit.TransactionReadAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.transaction.TransactionSort;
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
import org.mockito.ArgumentCaptor;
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

/**
 * MVC/contract tests for the three read-only transaction routes. Proves the frozen shapes, default
 * pagination, filters, sort handling, and stable problem responses served from Client Management.
 */
@WebMvcTest(TransactionController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class TransactionControllerTest {

    private static final Instant NOW = Instant.parse("2026-10-09T00:00:00Z");
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final UUID ACCOUNT_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID TRANSACTION_ID = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");
    private static final BankTransaction TRANSACTION = transaction();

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
    TransactionControllerTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @BeforeEach
    void activeAgent() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString(), anyBoolean())).thenReturn(actor());
        when(transactionQuery.listClientTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenReturn(pageOf(TRANSACTION));
        when(transactionQuery.listAccountTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenReturn(pageOf(TRANSACTION));
        when(transactionQuery.getTransaction(any(), any(), any())).thenReturn(TRANSACTION);
    }

    @Test
    void listClientTransactionsReturnsNestedPageShape() {
        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(readToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.items").asArray().hasSize(1);
        assertThat(result).bodyJson().extractingPath("$.items[0].transactionId").asString()
            .isEqualTo(TRANSACTION.transactionId().toString());
        assertThat(result).bodyJson().extractingPath("$.items[0].amount").asNumber().isEqualTo(1250.5);
        assertThat(result).bodyJson().extractingPath("$.items[0].currency").asString().isEqualTo("SGD");
        assertThat(result).bodyJson().extractingPath("$.items[0].status").asString().isEqualTo("COMPLETED");
        assertThat(result).bodyJson().extractingPath("$.page.page").asNumber().isEqualTo(0);
        assertThat(result).bodyJson().extractingPath("$.page.size").asNumber().isEqualTo(50);
        assertThat(result).bodyJson().extractingPath("$.page.totalElements").asNumber().isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.page.totalPages").asNumber().isEqualTo(1);
        assertThat(result).bodyJson().extractingPath("$.page.hasNext").asBoolean().isFalse();
        assertThat(result).bodyJson().extractingPath("$.page.hasPrevious").asBoolean().isFalse();
    }

    @Test
    void listClientTransactionsDefaultsToSizeFiftyAndOccurredAtDesc() {
        mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(readToken())
            .exchange();

        ArgumentCaptor<TransactionSort> sort = ArgumentCaptor.forClass(TransactionSort.class);
        ArgumentCaptor<Integer> page = ArgumentCaptor.forClass(Integer.class);
        ArgumentCaptor<Integer> size = ArgumentCaptor.forClass(Integer.class);
        org.mockito.Mockito.verify(transactionQuery).listClientTransactions(eq(CLIENT_ID), any(), sort.capture(),
            page.capture(), size.capture(), any(), any());

        assertThat(sort.getValue().direction()).isEqualTo(org.springframework.data.domain.Sort.Direction.DESC);
        assertThat(page.getValue()).isZero();
        assertThat(size.getValue()).isEqualTo(50);
    }

    @Test
    void listClientTransactionsForwardsFilters() {
        mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions"
                + "?status=PENDING&type=WITHDRAWAL&from=2026-09-01T00:00:00Z&to=2026-09-30T00:00:00Z")
            .with(readToken())
            .exchange();

        ArgumentCaptor<TransactionFilter> filter = ArgumentCaptor.forClass(TransactionFilter.class);
        org.mockito.Mockito.verify(transactionQuery).listClientTransactions(eq(CLIENT_ID), filter.capture(),
            any(), anyInt(), anyInt(), any(), any());

        assertThat(filter.getValue().status()).isEqualTo(TransactionStatus.PENDING);
        assertThat(filter.getValue().type()).isEqualTo(TransactionType.WITHDRAWAL);
        assertThat(filter.getValue().from()).isEqualTo(Instant.parse("2026-09-01T00:00:00Z"));
        assertThat(filter.getValue().to()).isEqualTo(Instant.parse("2026-09-30T00:00:00Z"));
        assertThat(filter.getValue().transactionId()).isNull();
    }

    @Test
    void listClientTransactionsForwardsTheTransactionIdFilter() {
        mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions?transactionId=" + TRANSACTION_ID)
            .with(readToken())
            .exchange();

        ArgumentCaptor<TransactionFilter> filter = ArgumentCaptor.forClass(TransactionFilter.class);
        org.mockito.Mockito.verify(transactionQuery).listClientTransactions(eq(CLIENT_ID), filter.capture(),
            any(), anyInt(), anyInt(), any(), any());

        assertThat(filter.getValue().transactionId()).isEqualTo(TRANSACTION_ID);
    }

    @Test
    void listClientTransactionsWithMalformedTransactionIdReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions?transactionId=not-a-uuid")
            .with(readToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void listClientTransactionsWithUnsupportedSortReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions?sort=amount,desc")
            .with(readToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void listClientTransactionsWithInvertedRangeReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions"
                + "?from=2026-09-30T00:00:00Z&to=2026-09-01T00:00:00Z")
            .with(readToken())
            .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void listClientTransactionsWithZeroOrExcessiveSizeReturnsBadRequest() {
        var zero = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions?size=0")
            .with(readToken()).exchange();
        var tooLarge = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions?size=101")
            .with(readToken()).exchange();

        assertThat(zero).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(tooLarge).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listClientTransactionsWithNegativePageReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions?page=-1")
            .with(readToken()).exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void listClientTransactionsForInaccessibleClientReturnsNotFoundProblem() {
        when(transactionQuery.listClientTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenThrow(new TransactionInaccessibleException());

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(readToken()).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
    }

    @Test
    void listClientTransactionsWhenDependencyUnavailableReturnsServiceUnavailable() {
        when(transactionQuery.listClientTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenThrow(new DependencyUnavailableException("Transaction read audit persistence"));

        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(readToken()).exchange();

        assertThat(result).hasStatus(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("dependency-unavailable");
    }

    @Test
    void listAccountTransactionsReturnsPageShape() {
        var result = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID + "/transactions")
            .with(readToken()).exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.items[0].accountId").asString()
            .isEqualTo(ACCOUNT_ID.toString());
        assertThat(result).bodyJson().extractingPath("$.page.size").asNumber().isEqualTo(50);
    }

    @Test
    void listAccountTransactionsForInaccessibleAccountReturnsSameNotFoundProblem() {
        when(transactionQuery.listAccountTransactions(any(), any(), any(), anyInt(), anyInt(), any(), any()))
            .thenThrow(new TransactionInaccessibleException());

        var result = mvc.get().uri("/api/v1/accounts/" + ACCOUNT_ID + "/transactions")
            .with(readToken()).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(result).bodyJson().extractingPath("$.detail").asString()
            .isEqualTo("The requested resource was not found");
    }

    @Test
    void getTransactionReturnsDetail() {
        var result = mvc.get().uri("/api/v1/transactions/" + TRANSACTION_ID)
            .with(readToken()).exchange();

        assertThat(result).hasStatus(HttpStatus.OK);
        assertThat(result).bodyJson().extractingPath("$.transactionId").asString()
            .isEqualTo(TRANSACTION.transactionId().toString());
        assertThat(result).bodyJson().extractingPath("$.type").asString().isEqualTo("DEPOSIT");
    }

    @Test
    void getAbsentOrInaccessibleTransactionReturnsIdenticalNotFoundProblem() {
        when(transactionQuery.getTransaction(any(), any(), any()))
            .thenThrow(new TransactionInaccessibleException());

        var result = mvc.get().uri("/api/v1/transactions/" + TRANSACTION_ID)
            .with(readToken()).exchange();

        assertThat(result).hasStatus(HttpStatus.NOT_FOUND);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("resource-not-found");
        assertThat(result).bodyJson().extractingPath("$.detail").asString()
            .isEqualTo("The requested resource was not found");
    }

    @Test
    void getTransactionWithMalformedUuidReturnsBadRequest() {
        var result = mvc.get().uri("/api/v1/transactions/not-a-uuid")
            .with(readToken()).exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("malformed-request");
    }

    @Test
    void transactionRoutesWithoutAuthenticationReturnUnauthorized() {
        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions").exchange();

        assertThat(result).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("authentication-required");
    }

    @Test
    void transactionRoutesWithAccountScopeOnlyReturnForbidden() {
        var result = mvc.get().uri("/api/v1/clients/" + CLIENT_ID + "/transactions")
            .with(jwt().jwt(token -> token
                .subject("agent-123")
                .claim("client_id", "test-frontend-client")
                .claim("scope", "accounts.read")))
            .exchange();

        assertThat(result).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(result).bodyJson().extractingPath("$.code").asString().isEqualTo("insufficient-scope");
    }

    private static org.springframework.test.web.servlet.request.RequestPostProcessor readToken() {
        return jwt().jwt(token -> token
            .subject("agent-123")
            .claim("client_id", "test-frontend-client")
            .claim("scope", "client-management/clients.read"));
    }

    private static TransactionPageResult pageOf(BankTransaction transaction) {
        return new TransactionPageResult(List.of(transaction), 0, 50, 1, 1, false, false);
    }

    private static BankTransaction transaction() {
        return BankTransaction.create("CORE_BANKING_SIMULATOR", "SIM-2026-000123", CLIENT_ID, ACCOUNT_ID,
            LEGAL_ENTITY_ID, TransactionType.DEPOSIT, new BigDecimal("1250.5000"), "SGD", NOW.minusSeconds(120),
            TransactionStatus.COMPLETED, NOW.minusSeconds(60), NOW);
    }

    private static Actor actor() {
        return new Actor("agent-123", "refresh-family-123", Instant.parse("2026-10-08T05:59:00Z"),
            "test-frontend-client", Set.of("client-management/clients.read"), AGENT_USER_ID, LEGAL_ENTITY_ID);
    }
}
