package com.scrooge.crm.accountmanagement.domain;

import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountCreationStore {
	private static final String ACCOUNT_CREATED = "ACCOUNT_CREATED";
	private final AccountRepository accounts;
	private final AuditOutboxRepository audits;
	private final ReservationCommitCommandRepository reservationCommits;
	private final Clock clock;

	public AccountCreationStore(AccountRepository accounts, AuditOutboxRepository audits,
			ReservationCommitCommandRepository reservationCommits, Clock clock) {
		this.accounts = accounts;
		this.audits = audits;
		this.reservationCommits = reservationCommits;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public Optional<Account> findReplay(String operationId, UUID actorId, UUID expectedClientId) {
		return audits.findByOperationIdAndActionAndActorSubject(operationId, ACCOUNT_CREATED, actorId.toString())
				.map(event -> {
					if (!event.clientId().equals(expectedClientId)) {
						throw new AccountException("idempotency-conflict",
								"Idempotency key was used for another request");
					}
					return active(event.accountId());
				});
	}

	@Transactional
	public Account persist(AccountService.CreateCommand command, AuthorizedActor actor, String correlationId,
			String operationId, UUID reservationId) {
		var now = clock.instant();
		var account = new Account(UUID.randomUUID(), command.clientId(), command.accountType(), command.accountStatus(),
				command.openingDate(), command.initialDeposit(), command.currency(), command.branchId(), now);
		accounts.save(account);
		audits.save(new AuditOutbox(UUID.randomUUID(), operationId, correlationId, actor.userId().toString(),
				command.clientId(), account.accountId(), ACCOUNT_CREATED, "SUCCESS", now));
		reservationCommits.save(new ReservationCommitCommand(UUID.randomUUID(), reservationId, correlationId, now));
		return account;
	}

	private Account active(UUID accountId) {
		return accounts.findById(accountId).filter(account -> account.deletedAt() == null)
				.orElseThrow(() -> new AccountException("account-not-found", "Account is unavailable"));
	}
}
