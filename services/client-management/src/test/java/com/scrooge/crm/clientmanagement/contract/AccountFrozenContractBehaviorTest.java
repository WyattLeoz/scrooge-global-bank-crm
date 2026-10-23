package com.scrooge.crm.clientmanagement.contract;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.api.AccountController;
import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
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
import com.scrooge.crm.contract.AbstractAccountFrozenContractBehavior;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Executes the shared frozen Account behavior against Client Management. */
@WebMvcTest(AccountController.class)
@Import({SecurityConfig.class, SecurityProblemHandler.class, CorrelationIdFilter.class, GlobalExceptionHandler.class})
@ImportAutoConfiguration({SecurityAutoConfiguration.class, ServletWebSecurityAutoConfiguration.class})
@EnableConfigurationProperties(CognitoProperties.class)
@ActiveProfiles("test")
class AccountFrozenContractBehaviorTest extends AbstractAccountFrozenContractBehavior {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");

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
    AccountFrozenContractBehaviorTest(MockMvcTester mvc) {
        this.mvc = mvc;
    }

    @BeforeEach
    void activeAgent() {
        when(liveAuthorization.authorizeApiRequest(any(), anyBoolean(), anyString())).thenReturn(actor());
    }

    @Override
    protected MockMvcTester mvc() {
        return mvc;
    }

    @Override
    protected void arrangeCreateSuccess() {
        when(accountService.create(any(), any(), any(), any())).thenReturn(account());
    }

    @Override
    protected void arrangeReadSuccess() {
        when(accountService.get(any(), any(), any())).thenReturn(account());
        when(accountService.list(any(), any(), any(), any()))
            .thenReturn(new PageImpl<>(List.of(account()), org.springframework.data.domain.PageRequest.of(0, 20), 1));
    }

    @Override
    protected void arrangeCreateFailures() {
        when(accountService.create(any(), any(), any(), any()))
            .thenThrow(DomainException.accountClientNotFound())
            .thenThrow(DomainException.idempotencyConflict())
            .thenThrow(new DependencyUnavailableException("User Management"));
    }

    @Override
    protected void arrangeGetNotFound() {
        when(accountService.get(any(), any(), any())).thenThrow(DomainException.accountNotFound());
    }

    @Override
    protected void arrangeListFailures() {
        when(accountService.list(any(), any(), any(), any()))
            .thenThrow(DomainException.accountClientNotFound())
            .thenThrow(new DependencyUnavailableException("User Management"));
    }

    @Override
    protected void arrangeDeleteFailures() {
        doThrow(DomainException.accountNotFound())
            .doThrow(new DependencyUnavailableException("User Management"))
            .when(accountService).delete(any(), any(), any(), any());
    }

    @Override
    protected void assertReplayUsedSameIdempotencyKey(String key) {
        verify(accountService, times(2)).create(any(), any(), any(), org.mockito.ArgumentMatchers.eq(key));
    }

    private static Account account() {
        return new Account(ACCOUNT_ID, CLIENT_ID, LEGAL_ENTITY_ID, "Savings", "Active",
            LocalDate.parse("2026-09-12"), new BigDecimal("1250.5000"), "SGD", "SG-CBD-01", NOW);
    }

    private static Actor actor() {
        return new Actor("agent-123", "refresh-family-123", NOW.minusSeconds(60),
            "test-frontend-client", Set.of("accounts.read", "accounts.write"), AGENT_USER_ID, LEGAL_ENTITY_ID);
    }
}
