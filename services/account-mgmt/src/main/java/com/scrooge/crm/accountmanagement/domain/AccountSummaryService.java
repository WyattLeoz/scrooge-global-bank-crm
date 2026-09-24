package com.scrooge.crm.accountmanagement.domain;

import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountSummaryService {
	private final AccountRepository accounts;
	private final String legalEntityId;

	public AccountSummaryService(AccountRepository accounts,
			@Value("${crm.security.legal-entity-id}") String legalEntityId) {
		this.accounts = accounts;
		this.legalEntityId = legalEntityId;
	}

	@Transactional(readOnly = true)
	public AccountSummary summarize(UUID clientId, String requestedLegalEntityId) {
		if (!legalEntityId.equals(requestedLegalEntityId)) {
			throw new AccountException("client-not-found", "Client is unavailable");
		}
		return new AccountSummary(clientId, Math.toIntExact(accounts.countByClientIdAndDeletedAtIsNull(clientId)));
	}
}
