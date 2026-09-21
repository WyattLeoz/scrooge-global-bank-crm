package com.scrooge.crm.accountmanagement.infrastructure.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class AuditContractConfigurationTest {
	@Test
	void auditRegistrationRequestsOnlyTheApprovedWriteScope() throws IOException {
		String configuration = Files.readString(Path.of("src/main/resources/application.yml"));
		assertThat(configuration).contains("user-management-audit:")
				.contains("scope: user-management/audit-events.write");
	}

	@Test
	void accountCanonicalFixtureMatchesTheOwnerFixture() throws IOException {
		String producer = Files.readString(Path.of("src/test/resources/contracts/audit/account-created.json"));
		String owner = Files
				.readString(Path.of("../user-management/src/test/resources/contracts/audit/account-created.json"));
		assertThat(producer).isEqualTo(owner);
	}

	@Test
	void accountDeploymentUsesUserManagementAsTheAuditOwner() throws IOException {
		String terraform = Files.readString(Path.of("infra/main.tf"));
		String configuration = Files.readString(Path.of("src/main/resources/application.yml"));
		assertThat(terraform).doesNotContain("audit_service_url", "AUDIT_SERVICE_URL");
		assertThat(configuration).doesNotContain("audit-base-url", "AUDIT_SERVICE_URL");
	}
}
