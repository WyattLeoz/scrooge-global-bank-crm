package com.scrooge.crm.accountmanagement.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountSummaryServiceTest {
	private final AccountRepository accounts = mock(AccountRepository.class);
	private final AccountSummaryService service = new AccountSummaryService(accounts, "SG");

	@Test
	void returnsOnlyTheActiveAccountCount() {
		var clientId = UUID.randomUUID();
		when(accounts.countByClientIdAndDeletedAtIsNull(clientId)).thenReturn(2L);

		var summary = service.summarize(clientId, "SG");

		assertEquals(clientId, summary.clientId());
		assertEquals(2, summary.activeAccountCount());
	}

	@Test
	void legalEntityMismatchIsIndistinguishableFromAnUnavailableClient() {
		var failure = assertThrows(AccountException.class, () -> service.summarize(UUID.randomUUID(), "OTHER"));

		assertEquals("client-not-found", failure.code());
		verifyNoInteractions(accounts);
	}
}
