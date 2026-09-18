package com.scrooge.crm.accountmanagement.domain;

import static com.scrooge.crm.accountmanagement.domain.ClientAuthorizationPort.ClientAction.CREATE_ACCOUNT;
import static com.scrooge.crm.accountmanagement.domain.ClientAuthorizationPort.ClientAction.DELETE_ACCOUNT;
import static com.scrooge.crm.accountmanagement.domain.ClientAuthorizationPort.ClientAction.READ_ACCOUNTS;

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
	private static final String ACCOUNT_CREATED = "ACCOUNT_CREATED";
	private static final String ACCOUNT_DELETED = "ACCOUNT_DELETED";
	private static final String ACCOUNT_READ = "ACCOUNT_READ";
	private static final String ACCOUNTS_LISTED = "ACCOUNTS_LISTED";

	private final AccountRepository accounts;
	private final AuditOutboxRepository audits;
	private final ClientAuthorizationPort clients;
	private final TransactionReferencePort transactions;
	private final Clock clock;

	public AccountService(AccountRepository accounts, AuditOutboxRepository audits, ClientAuthorizationPort clients,
			TransactionReferencePort transactions, Clock clock) {
		this.accounts = accounts;
		this.audits = audits;
		this.clients = clients;
		this.transactions = transactions;
		this.clock = clock;
	}

	@Transactional
	public Account create(CreateCommand command, ClientAuthorizationPort.Actor actor, String correlationId,
			String operationId) {
		clients.authorize(command.clientId(), actor, CREATE_ACCOUNT, correlationId);

		var prior = audits.findByOperationIdAndActionAndActorSubject(operationId, ACCOUNT_CREATED, actor.subject());
		if (prior.isPresent()) {
			if (!prior.get().clientId().equals(command.clientId())) {
				throw new AccountException("idempotency-conflict", "Idempotency key was used for another request");
			}
			return active(prior.get().accountId());
		}

		var accountId = UUID.randomUUID();
		var now = clock.instant();
		var account = new Account(accountId, command.clientId(), command.accountType(), command.accountStatus(),
				command.openingDate(), command.initialDeposit(), command.currency(), command.branchId(), now);
		accounts.save(account);
		audits.save(event(operationId, correlationId, actor, command.clientId(), accountId, ACCOUNT_CREATED, now));
		return account;
	}

	@Transactional
	public Page<Account> list(UUID clientId, Pageable page, ClientAuthorizationPort.Actor actor, String correlationId) {
		clients.authorize(clientId, actor, READ_ACCOUNTS, correlationId);
		var result = accounts.findByClientIdAndDeletedAtIsNull(clientId, page);
		audits.save(readEvent(correlationId, actor, clientId, null, ACCOUNTS_LISTED));
		return result;
	}

	@Transactional
	public Account get(UUID accountId, ClientAuthorizationPort.Actor actor, String correlationId) {
		var account = active(accountId);
		clients.authorize(account.clientId(), actor, READ_ACCOUNTS, correlationId);
		audits.save(readEvent(correlationId, actor, account.clientId(), accountId, ACCOUNT_READ));
		return account;
	}

	@Transactional
	public void delete(UUID accountId, ClientAuthorizationPort.Actor actor, String correlationId, String operationId) {
		var account = accounts.findIncludingDeleted(accountId).orElseThrow(this::notFound);
		clients.authorize(account.clientId(), actor, DELETE_ACCOUNT, correlationId);
		if (account.deletedAt() != null) {
			return;
		}
		if (transactions.hasReferences(accountId, actor.accessToken(), correlationId)) {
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

	private AuditOutbox event(String operationId, String correlationId, ClientAuthorizationPort.Actor actor,
			UUID clientId, UUID accountId, String action, Instant occurredAt) {
		return new AuditOutbox(UUID.randomUUID(), operationId, correlationId, actor.subject(), clientId, accountId,
				action, "SUCCESS", occurredAt);
	}

	private AuditOutbox readEvent(String correlationId, ClientAuthorizationPort.Actor actor, UUID clientId,
			UUID accountId, String action) {
		return event(UUID.randomUUID().toString(), correlationId, actor, clientId, accountId, action, clock.instant());
	}

	public record CreateCommand(UUID clientId, String accountType, String accountStatus, LocalDate openingDate,
			BigDecimal initialDeposit, String currency, String branchId) {
	}
}
