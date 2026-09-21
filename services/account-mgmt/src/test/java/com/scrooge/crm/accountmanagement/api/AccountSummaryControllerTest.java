package com.scrooge.crm.accountmanagement.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.scrooge.crm.accountmanagement.domain.AccountSummary;
import com.scrooge.crm.accountmanagement.domain.AccountSummaryService;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AccountSummaryControllerTest {
	@Test
	void mapsTheExistingClientConsumerContract() {
		var service = mock(AccountSummaryService.class);
		var controller = new AccountSummaryController(service);
		var clientId = UUID.randomUUID();
		when(service.summarize(clientId, "SG")).thenReturn(new AccountSummary(clientId, 3));

		var response = controller.summarize(clientId, "SG");

		assertEquals(clientId, response.clientId());
		assertEquals(3, response.activeAccountCount());
	}
}
