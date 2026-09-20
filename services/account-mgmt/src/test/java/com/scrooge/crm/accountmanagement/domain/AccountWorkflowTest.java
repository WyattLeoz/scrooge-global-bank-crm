package com.scrooge.crm.accountmanagement.domain;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.client.ResourceAccessException;

class AccountWorkflowTest {
	private final AccountRepository accounts = mock(AccountRepository.class);
	private final AuditOutboxRepository audits = mock(AuditOutboxRepository.class);
	private final ClientAuthorizationPort clients = mock(ClientAuthorizationPort.class);
	private final TransactionReferencePort transactions = mock(TransactionReferencePort.class);
	private final Clock clock = Clock.fixed(Instant.parse("2026-09-12T08:00:00Z"), ZoneOffset.UTC);
	private final AccountService service = new AccountService(accounts, audits, clients, transactions, clock);
	private final UUID clientId = UUID.randomUUID();
	private final ClientAuthorizationPort.Actor actor = new ClientAuthorizationPort.Actor("actor", "token", "sg");

	@Test
	void listRequiresClientAuthorizationAndWritesAnAuditEvent() {
		when(accounts.findByClientIdAndDeletedAtIsNull(eq(clientId), any())).thenReturn(Page.empty());

		service.list(clientId, PageRequest.of(0, 20), actor, "c");

		verify(clients).authorize(clientId, actor, ClientAuthorizationPort.ClientAction.READ_ACCOUNTS, "c");
		verify(audits).save(org.mockito.ArgumentMatchers.argThat(event -> event.clientId().equals(clientId)
				&& event.accountId() == null && event.action().equals("ACCOUNTS_LISTED")));
	}

	@Test
	void individualReadAuthorizesStoredClientRelationshipAndWritesAnAuditEvent() {
		var account = account();
		when(accounts.findById(account.accountId())).thenReturn(Optional.of(account));

		service.get(account.accountId(), actor, "c");

		verify(clients).authorize(clientId, actor, ClientAuthorizationPort.ClientAction.READ_ACCOUNTS, "c");
		verify(audits).save(org.mockito.ArgumentMatchers.argThat(event -> event.clientId().equals(clientId)
				&& event.accountId().equals(account.accountId()) && event.action().equals("ACCOUNT_READ")));
	}

	@Test
	void unavailableClientServicePreventsCreation() {
		doThrow(new ResourceAccessException("timeout")).when(clients).authorize(eq(clientId), eq(actor), any(), any());

		assertThrows(ResourceAccessException.class, () -> service.create(command(), actor, "c", "op"));
		verify(accounts, never()).save(any());
		verify(audits, never()).save(any());
	}

	@Test
	void creationRetryReturnsOriginalWithoutDuplicateWrite() {
		var account = account();
		var event = new AuditOutbox(UUID.randomUUID(), "op", "c", "actor", clientId, account.accountId(),
				"ACCOUNT_CREATED", "SUCCESS", clock.instant());
		when(audits.findByOperationIdAndActionAndActorSubject("op", "ACCOUNT_CREATED", "actor"))
				.thenReturn(Optional.of(event));
		when(accounts.findById(account.accountId())).thenReturn(Optional.of(account));

		var result = service.create(command(), actor, "c", "op");

		assertSame(account, result);
		verify(accounts, never()).save(any());
	}

	@Test
	void repeatedDeletionIsIdempotentAfterAuthorization() {
		var account = account();
		account.delete(clock.instant());
		when(accounts.findIncludingDeleted(account.accountId())).thenReturn(Optional.of(account));

		service.delete(account.accountId(), actor, "c", "op");

		verify(clients).authorize(clientId, actor, ClientAuthorizationPort.ClientAction.DELETE_ACCOUNT, "c");
		verifyNoInteractions(transactions);
		verify(audits, never()).save(any());
	}

	private Account account() {
		return new Account(UUID.randomUUID(), clientId, "Checking", "Active", LocalDate.parse("2026-09-12"),
				BigDecimal.ZERO, "SGD", "SG-1", clock.instant());
	}

	private AccountService.CreateCommand command() {
		return new AccountService.CreateCommand(clientId, "Savings", "Pending", LocalDate.parse("2026-09-12"),
				BigDecimal.ZERO, "SGD", "B");
	}
}
