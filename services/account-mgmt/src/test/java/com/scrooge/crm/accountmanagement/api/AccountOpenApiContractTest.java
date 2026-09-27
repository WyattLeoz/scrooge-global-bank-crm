package com.scrooge.crm.accountmanagement.api;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class AccountOpenApiContractTest {
	@Test
	void canonicalContractContainsMachineAccountSummary() throws IOException {
		var contract = Files.readString(Path.of("openapi/account-management.yaml"));

		assertTrue(contract.contains("/internal/v1/client-account-summaries/{clientId}:"));
		assertTrue(contract.contains("account-management/internal.access"));
		assertTrue(contract.contains("ClientAccountSummary:"));
		assertTrue(contract.contains("activeAccountCount:"));
	}
}
