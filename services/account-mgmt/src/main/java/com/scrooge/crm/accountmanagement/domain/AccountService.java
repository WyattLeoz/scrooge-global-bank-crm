package com.scrooge.crm.accountmanagement.domain;

import static com.scrooge.crm.accountmanagement.domain.ClientCoordinationPort.ClientAction.DELETE_ACCOUNT;
import static com.scrooge.crm.accountmanagement.domain.ClientCoordinationPort.ClientAction.READ_ACCOUNTS;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
	private static final String ACCOUNT_DELETED = "ACCOUNT_DELETED";
	private static final String ACCOUNT_READ = "ACCOUNT_READ";
	private static final String ACCOUNTS_LISTED = "ACCOUNTS_LISTED";

	private final AccountRepository accounts;
	private final AuditOutboxRepository audits;
	private final AccountCreationStore creationStore;
	private final CurrentUserAuthorizationPort users;
	private final ClientCoordinationPort clients;
	private final TransactionReferencePort transactions;
	private final Clock clock;

	public AccountService(AccountRepository accounts, AuditOutboxRepository audits, AccountCreationStore creationStore,
			CurrentUserAuthorizationPort users, ClientCoordinationPort clients, TransactionReferencePort transactions,
			Clock clock) {
		this.accounts = accounts;
		this.audits = audits;
		this.creationStore = creationStore;
		this.users = users;
		this.clients = clients;
		this.transactions = transactions;
		this.clock = clock;
	}

	public Account create(CreateCommand command, RequestActor request, String correlationId, String operationId) {
		var actor = users.authorize(request, true);
		var eligibility = clients.checkEligibility(command.clientId(), actor, correlationId);
		if (!eligibility.eligible()) {
			throw new AccountException("client-not-found", "Client is unavailable");
		}

		var replay = creationStore.findReplay(operationId, actor.userId(), command.clientId());
		if (replay.isPresent()) {
			return replay.get();
		}

		var reservation = clients.acquireReservation(command.clientId(), actor, operationId, correlationId);
		try {
			return creationStore.persist(command, actor, correlationId, operationId, reservation.reservationId());
		} catch (RuntimeException persistenceFailure) {
			try {
				clients.releaseReservation(reservation.reservationId(), "ACCOUNT_CREATION_FAILED", correlationId);
			} catch (RuntimeException releaseFailure) {
				persistenceFailure.addSuppressed(releaseFailure);
			}
			throw persistenceFailure;
		}
	}

	@Transactional
	public Page<Account> list(UUID clientId, Pageable page, RequestActor request, String correlationId) {
		var actor = users.authorize(request, false);
		clients.authorize(clientId, actor, READ_ACCOUNTS, correlationId);
		var result = accounts.findByClientIdAndDeletedAtIsNull(clientId, page);
		audits.save(readEvent(correlationId, actor, clientId, null, ACCOUNTS_LISTED));
		return result;
	}

	@Transactional
	public Account get(UUID accountId, RequestActor request, String correlationId) {
		var actor = users.authorize(request, false);
		var account = active(accountId);
		clients.authorize(account.clientId(), actor, READ_ACCOUNTS, correlationId);
		audits.save(readEvent(correlationId, actor, account.clientId(), accountId, ACCOUNT_READ));
		return account;
	}

	@Transactional
	public void delete(UUID accountId, RequestActor request, String correlationId, String operationId) {
		var actor = users.authorize(request, true);
		var account = accounts.findIncludingDeleted(accountId).orElseThrow(this::notFound);
		clients.authorize(account.clientId(), actor, DELETE_ACCOUNT, correlationId);
		if (account.deletedAt() != null) {
			return;
		}
		if (transactions.hasReferences(accountId, request.accessToken(), correlationId)) {
			throw new AccountException("dependent-transactions",
					"Account cannot be deleted while transaction references exist");
		}

		var now = clock.instant();
		account.delete(now);
		audits.save(event(operationId, correlationId, actor, account.clientId(), accountId, ACCOUNT_DELETED, now));
	}

	private Account active(UUID accountId) {
		return accounts.findById(accountId).filter(account -> account.deletedAt() == null).orElseThrow(this::notFound);
	}

	private AccountException notFound() {
		return new AccountException("account-not-found", "Account is unavailable");
	}

	private AuditOutbox event(String operationId, String correlationId, AuthorizedActor actor, UUID clientId,
			UUID accountId, String action, Instant occurredAt) {
		return new AuditOutbox(UUID.randomUUID(), operationId, correlationId, actor.userId().toString(), clientId,
				accountId, action, "SUCCEEDED", occurredAt);
	}

	private AuditOutbox readEvent(String correlationId, AuthorizedActor actor, UUID clientId, UUID accountId,
			String action) {
		return event(UUID.randomUUID().toString(), correlationId, actor, clientId, accountId, action, clock.instant());
	}

	public record CreateCommand(UUID clientId, String accountType, String accountStatus, LocalDate openingDate,
			BigDecimal initialDeposit, String currency, String branchId) {
	}
}
