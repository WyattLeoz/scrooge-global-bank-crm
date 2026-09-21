package com.scrooge.crm.accountmanagement.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

class AccountServiceTest {
	private final AccountRepository accounts = mock(AccountRepository.class);
	private final AuditOutboxRepository audits = mock(AuditOutboxRepository.class);
	private final AccountCreationStore creationStore = mock(AccountCreationStore.class);
	private final CurrentUserAuthorizationPort users = mock(CurrentUserAuthorizationPort.class);
	private final ClientCoordinationPort clients = mock(ClientCoordinationPort.class);
	private final TransactionReferencePort transactions = mock(TransactionReferencePort.class);
	private final Clock clock = Clock.fixed(Instant.parse("2026-09-12T08:00:00Z"), ZoneOffset.UTC);
	private final AccountService service = new AccountService(accounts, audits, creationStore, users, clients,
			transactions, clock);
	private final UUID clientId = UUID.randomUUID();
	private final UUID userId = UUID.randomUUID();
	private final RequestActor request = new RequestActor("subject", "session", clock.instant(), "sg", "human-token",
			true);
	private final AuthorizedActor actor = new AuthorizedActor(userId, "AGENT", "ACTIVE", request);

	@BeforeEach
	void authorizeUser() {
		when(users.authorize(any(), any(Boolean.class))).thenReturn(actor);
	}

	@Test
	void creationUsesEligibilityReservationAndDurableLocalPersistence() {
		var reservationId = UUID.randomUUID();
		var created = account();
		when(clients.checkEligibility(clientId, actor, "corr"))
				.thenReturn(new ClientCoordinationPort.Eligibility(true, null, clock.instant()));
		when(creationStore.findReplay("op", userId, clientId)).thenReturn(Optional.empty());
		when(clients.acquireReservation(clientId, actor, "op", "corr")).thenReturn(
				new ClientCoordinationPort.Reservation(reservationId, "ACQUIRED", clock.instant().plusSeconds(30)));
		when(creationStore.persist(command(), actor, "corr", "op", reservationId)).thenReturn(created);

		assertSame(created, service.create(command(), request, "corr", "op"));

		verify(users).authorize(request, true);
		verify(clients).checkEligibility(clientId, actor, "corr");
		verify(clients).acquireReservation(clientId, actor, "op", "corr");
		verify(creationStore).persist(command(), actor, "corr", "op", reservationId);
		verify(clients, never()).commitReservation(any(), any());
	}

	@Test
	void persistenceFailureReleasesReservationWithoutMaskingOriginalFailure() {
		var reservationId = UUID.randomUUID();
		var failure = new IllegalStateException("database failed");
		when(clients.checkEligibility(clientId, actor, "corr"))
				.thenReturn(new ClientCoordinationPort.Eligibility(true, null, clock.instant()));
		when(creationStore.findReplay("op", userId, clientId)).thenReturn(Optional.empty());
		when(clients.acquireReservation(clientId, actor, "op", "corr")).thenReturn(
				new ClientCoordinationPort.Reservation(reservationId, "ACQUIRED", clock.instant().plusSeconds(30)));
		when(creationStore.persist(command(), actor, "corr", "op", reservationId)).thenThrow(failure);

		assertSame(failure,
				assertThrows(IllegalStateException.class, () -> service.create(command(), request, "corr", "op")));
		verify(clients).releaseReservation(reservationId, "ACCOUNT_CREATION_FAILED", "corr");
	}

	@Test
	void replayPerformsFreshAuthorizationButDoesNotAcquireAnotherReservation() {
		var existing = account();
		when(clients.checkEligibility(clientId, actor, "corr"))
				.thenReturn(new ClientCoordinationPort.Eligibility(true, null, clock.instant()));
		when(creationStore.findReplay("op", userId, clientId)).thenReturn(Optional.of(existing));

		assertSame(existing, service.create(command(), request, "corr", "op"));

		verify(users).authorize(request, true);
		verify(clients).checkEligibility(clientId, actor, "corr");
		verify(clients, never()).acquireReservation(any(), any(), any(), any());
	}

	@Test
	void deniedEligibilityCreatesNoLocalState() {
		when(clients.checkEligibility(clientId, actor, "corr"))
				.thenReturn(new ClientCoordinationPort.Eligibility(false, "CLIENT_UNAVAILABLE", clock.instant()));

		var failure = assertThrows(AccountException.class, () -> service.create(command(), request, "corr", "op"));
		assertEquals("client-not-found", failure.code());
		verifyNoInteractions(creationStore);
	}

	@Test
	void listUsesFreshUserAndClientAuthorizationAndWritesAudit() {
		when(accounts.findByClientIdAndDeletedAtIsNull(eq(clientId), any())).thenReturn(Page.empty());

		service.list(clientId, PageRequest.of(0, 20), request, "corr");

		verify(users).authorize(request, false);
		verify(clients).authorize(clientId, actor, ClientCoordinationPort.ClientAction.READ_ACCOUNTS, "corr");
		ArgumentCaptor<AuditOutbox> captured = ArgumentCaptor.forClass(AuditOutbox.class);
		verify(audits).save(captured.capture());
		assertEquals(userId.toString(), captured.getValue().actorId());
		assertNotEquals(request.subject(), captured.getValue().actorId());
		assertEquals("SUCCEEDED", captured.getValue().outcome());
		assertEquals(AuditDeliveryStatus.PENDING, captured.getValue().deliveryStatus());
	}

	@Test
	void transactionReferenceBlocksDeletionAfterFreshAuthorization() {
		var account = account();
		when(accounts.findIncludingDeleted(account.accountId())).thenReturn(Optional.of(account));
		when(transactions.hasReferences(account.accountId(), "human-token", "corr")).thenReturn(true);

		var failure = assertThrows(AccountException.class,
				() -> service.delete(account.accountId(), request, "corr", "op"));

		assertEquals("dependent-transactions", failure.code());
		verify(users).authorize(request, true);
		verify(clients).authorize(clientId, actor, ClientCoordinationPort.ClientAction.DELETE_ACCOUNT, "corr");
		verify(audits, never()).save(any());
	}

	@Test
	void clientDependencyFailureStopsBeforeAccountRead() {
		doThrow(new IllegalStateException("client unavailable")).when(clients).authorize(clientId, actor,
				ClientCoordinationPort.ClientAction.READ_ACCOUNTS, "corr");

		assertThrows(IllegalStateException.class, () -> service.list(clientId, PageRequest.of(0, 20), request, "corr"));
		verify(accounts, never()).findByClientIdAndDeletedAtIsNull(any(), any());
	}

	private Account account() {
		return new Account(UUID.randomUUID(), clientId, "Savings", "Active", LocalDate.parse("2026-09-12"),
				BigDecimal.ZERO, "SGD", "SG-01", clock.instant());
	}

	private AccountService.CreateCommand command() {
		return new AccountService.CreateCommand(clientId, "Savings", "Pending", LocalDate.parse("2026-09-12"),
				new BigDecimal("12.3400"), "SGD", "SG-01");
	}
}
