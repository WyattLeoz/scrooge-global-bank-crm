package com.scrooge.crm.accountmanagement.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.scrooge.crm.accountmanagement.domain.Account;
import com.scrooge.crm.accountmanagement.domain.AccountRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("local")
@Testcontainers(disabledWithoutDocker = true)
class AccountSummaryRepositoryIT {
	@Container
	@ServiceConnection
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	@Autowired
	AccountRepository accounts;

	@Test
	void countsOnlyAccountsThatAreNotSoftDeleted() {
		var clientId = UUID.randomUUID();
		accounts.save(account(clientId));
		var deleted = account(clientId);
		deleted.delete(Instant.parse("2026-09-20T10:05:00Z"));
		accounts.save(deleted);
		accounts.save(account(UUID.randomUUID()));
		accounts.flush();

		assertEquals(1, accounts.countByClientIdAndDeletedAtIsNull(clientId));
	}

	private Account account(UUID clientId) {
		return new Account(UUID.randomUUID(), clientId, "Savings", "Active", LocalDate.parse("2026-09-20"),
				BigDecimal.ZERO, "SGD", "SG-01", Instant.parse("2026-09-20T10:00:00Z"));
	}
}
