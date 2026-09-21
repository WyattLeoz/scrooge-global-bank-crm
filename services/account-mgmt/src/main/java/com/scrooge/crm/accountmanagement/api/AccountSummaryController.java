package com.scrooge.crm.accountmanagement.api;

import com.scrooge.crm.accountmanagement.api.dto.ClientAccountSummaryResponse;
import com.scrooge.crm.accountmanagement.domain.AccountSummaryService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/internal/v1/client-account-summaries")
@Validated
public class AccountSummaryController {
	private final AccountSummaryService summaries;

	public AccountSummaryController(AccountSummaryService summaries) {
		this.summaries = summaries;
	}

	@GetMapping("/{clientId}")
	@PreAuthorize("hasAuthority('SCOPE_account-management/internal.access')")
	public ClientAccountSummaryResponse summarize(@PathVariable UUID clientId,
			@RequestHeader("X-Legal-Entity-ID") @NotBlank @Size(max = 64) String legalEntityId) {
		return ClientAccountSummaryResponse.from(summaries.summarize(clientId, legalEntityId));
	}
}
