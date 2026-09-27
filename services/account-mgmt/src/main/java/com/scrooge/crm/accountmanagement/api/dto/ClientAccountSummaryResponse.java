package com.scrooge.crm.accountmanagement.api.dto;

import com.scrooge.crm.accountmanagement.domain.AccountSummary;
import java.util.UUID;

public record ClientAccountSummaryResponse(UUID clientId, int activeAccountCount) {
	public static ClientAccountSummaryResponse from(AccountSummary summary) {
		return new ClientAccountSummaryResponse(summary.clientId(), summary.activeAccountCount());
	}
}
