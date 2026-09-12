package com.scrooge.crm.accountmanagement.domain;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;

class AccountServiceTest {
  AccountRepository accounts = mock(AccountRepository.class);
  AuditOutboxRepository audits = mock(AuditOutboxRepository.class);
  ClientAuthorizationPort clients = mock(ClientAuthorizationPort.class);
  TransactionReferencePort transactions = mock(TransactionReferencePort.class);
  Clock clock = Clock.fixed(Instant.parse("2026-09-12T08:00:00Z"), ZoneOffset.UTC);
  AccountService service = new AccountService(accounts, audits, clients, transactions, clock);
  UUID client = UUID.randomUUID();
  ClientAuthorizationPort.Actor actor = new ClientAuthorizationPort.Actor("user-1", "token", "sg-bank");

  AccountService.CreateCommand command() {
    return new AccountService.CreateCommand(client, "Savings", "Pending", LocalDate.parse("2026-09-12"),
        new BigDecimal("12.3400"), "SGD", "SG-01");
  }

  @Test
  void creationAuthorizesPersistsAndAuditsAtomically() {
    when(audits.findByOperationIdAndActionAndActorSubject("op", "ACCOUNT_CREATED", "user-1"))
        .thenReturn(Optional.empty());
    var a = service.create(command(), actor, "corr", "op");
    verify(clients).authorize(client, actor, ClientAuthorizationPort.ClientAction.CREATE_ACCOUNT, "corr");
    verify(accounts).save(a);
    verify(audits).save(any());
    assertEquals(new BigDecimal("12.3400"), a.initialDeposit());
  }

  @Test
  void transactionReferenceBlocksDeletion() {
    var a = new Account(UUID.randomUUID(), client, "Savings", "Active", LocalDate.now(), BigDecimal.ZERO, "SGD",
        "SG-01", clock.instant());
    when(accounts.findIncludingDeleted(a.accountId())).thenReturn(Optional.of(a));
    when(transactions.hasReferences(a.accountId(), "token", "corr")).thenReturn(true);
    var e = assertThrows(AccountException.class, () -> service.delete(a.accountId(), actor, "corr", "op"));
    assertEquals("dependent-transactions", e.code());
    verify(audits, never()).save(any());
  }

  @Test
  void clientFailurePreventsCreation() {
    doThrow(new RuntimeException("client unavailable")).when(clients).authorize(any(), any(), any(), any());
    assertThrows(RuntimeException.class, () -> service.create(command(), actor, "corr", "op"));
    verifyNoInteractions(accounts, audits);
  }
}
