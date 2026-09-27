package com.scrooge.crm.accountmanagement.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.math.BigDecimal;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers(disabledWithoutDocker = true)
class AccountSchemaIT {
	/** The service's own schema, matching spring.flyway.default-schema. */
	private static final String SCHEMA = "account_management";

	@Container
	static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

	@BeforeAll
	static void migrate() {
		Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
				.defaultSchema(SCHEMA).schemas(SCHEMA).locations("classpath:db/migration/account-management").load()
				.migrate();
	}

	@Test
	void schemaPersistsExactFourPlaceMoney() {
		insertAccount(new BigDecimal("123456789012345.6789"));

		try (var connection = connection();
				var statement = connection.createStatement();
				var result = statement.executeQuery("select initial_deposit from bank_account limit 1")) {
			assertTrue(result.next());
			assertEquals(new BigDecimal("123456789012345.6789"), result.getBigDecimal(1));
		} catch (SQLException exception) {
			fail(exception);
		}
	}

	@Test
	void databaseRejectsNegativeMoney() {
		assertThrows(RuntimeException.class, () -> insertAccount(new BigDecimal("-0.0001")));
	}

	@Test
	void clientLevelAuditEventDoesNotRequireAnAccountId() {
		try (var connection = connection(); var statement = connection.prepareStatement("""
				insert into audit_outbox(
				  event_id, operation_id, correlation_id, actor_id, client_id,
				  account_id, action, outcome, occurred_at, next_attempt_at
				) values (?, ?, ?, ?, ?, ?, ?, ?, now(), now())
				""")) {
			statement.setObject(1, UUID.randomUUID());
			statement.setString(2, UUID.randomUUID().toString());
			statement.setString(3, "correlation");
			statement.setString(4, "actor");
			statement.setObject(5, UUID.randomUUID());
			statement.setObject(6, null);
			statement.setString(7, "ACCOUNTS_LISTED");
			statement.setString(8, "SUCCEEDED");
			statement.executeUpdate();

			try (var result = connection.createStatement().executeQuery("""
					select account_id, delivery_status, next_attempt_at, attempts, redrive_count
					from audit_outbox where action = 'ACCOUNTS_LISTED'
					""")) {
				assertTrue(result.next());
				assertNull(result.getObject(1));
				assertEquals("PENDING", result.getString(2));
				assertTrue(result.getTimestamp(3) != null);
				assertEquals(0, result.getInt(4));
				assertEquals(0, result.getInt(5));
			}
		} catch (SQLException exception) {
			fail(exception);
		}
	}

	@Test
	void databaseRejectsAnInconsistentAuditDeliveryState() {
		try (var connection = connection(); var statement = connection.prepareStatement("""
				insert into audit_outbox(
				  event_id, operation_id, correlation_id, actor_id, client_id,
				  account_id, action, outcome, occurred_at, next_attempt_at, delivery_status
				) values (?, ?, 'correlation', 'actor', ?, ?, 'ACCOUNT_CREATED', 'SUCCEEDED', now(), now(), 'DELIVERED')
				""")) {
			statement.setObject(1, UUID.randomUUID());
			statement.setString(2, UUID.randomUUID().toString());
			statement.setObject(3, UUID.randomUUID());
			statement.setObject(4, UUID.randomUUID());
			var rejected = assertThrows(SQLException.class, statement::executeUpdate);
			assertTrue(rejected.getMessage().contains("ck_audit_outbox_delivery_state"));
		} catch (SQLException exception) {
			fail(exception);
		}
	}

	@Test
	void replayUniquenessUsesTheAuthoritativeActorId() {
		try (var connection = connection(); var result = connection.createStatement().executeQuery("""
				select string_agg(a.attname, ',' order by a.attname)
				from pg_constraint c
				join pg_attribute a on a.attrelid = c.conrelid and a.attnum = any(c.conkey)
				where c.conname = 'uq_audit_outbox_operation_action_actor'
				""")) {
			assertTrue(result.next());
			assertEquals("action,actor_id,operation_id", result.getString(1));
		} catch (SQLException exception) {
			fail(exception);
		}
	}

	private static void insertAccount(BigDecimal amount) {
		try (var connection = connection(); var statement = connection.prepareStatement("""
				insert into bank_account(
				  account_id, client_id, account_type, account_status, opening_date,
				  initial_deposit, currency, branch_id, created_at
				) values (?, ?, ?, ?, ?, ?, ?, ?, now())
				""")) {
			statement.setObject(1, UUID.randomUUID());
			statement.setObject(2, UUID.randomUUID());
			statement.setString(3, "Savings");
			statement.setString(4, "Pending");
			statement.setObject(5, LocalDate.parse("2026-09-12"));
			statement.setBigDecimal(6, amount);
			statement.setString(7, "SGD");
			statement.setString(8, "SG-01");
			statement.executeUpdate();
		} catch (SQLException exception) {
			throw new RuntimeException(exception);
		}
	}

	private static java.sql.Connection connection() throws SQLException {
		String url = postgres.getJdbcUrl();
		return DriverManager.getConnection(url + (url.contains("?") ? "&" : "?") + "currentSchema=" + SCHEMA,
				postgres.getUsername(), postgres.getPassword());
	}
}
