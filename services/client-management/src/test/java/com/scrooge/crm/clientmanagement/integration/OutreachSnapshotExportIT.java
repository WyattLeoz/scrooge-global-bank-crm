package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import com.scrooge.crm.clientmanagement.infrastructure.cognito.OutreachPostgres17;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientmanagement.domain.account.Account;
import com.scrooge.crm.clientmanagement.domain.account.AccountRepository;
import com.scrooge.crm.clientmanagement.domain.client.*;
import com.scrooge.crm.clientmanagement.domain.outreach.*;
import com.scrooge.crm.clientmanagement.domain.security.OutreachMachineIdentity;
import com.scrooge.crm.clientmanagement.infrastructure.outreach.JdbcOutreachSnapshotStore;
import java.math.BigDecimal;
import java.sql.Connection;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

/** Required source tests: Docker absence is a failure, never an integration skip. */
@SpringBootTest(properties = "crm.cognito.outreach-client-id=outreach-machine")
@org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
@org.springframework.context.annotation.Import(OutreachSnapshotExportIT.TokenConfig.class)
@ActiveProfiles("test")
@Testcontainers
class OutreachSnapshotExportIT {
    @Container @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(OutreachPostgres17.IMAGE);
    @org.springframework.boot.test.context.TestConfiguration
    static class TokenConfig {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        org.springframework.security.oauth2.jwt.JwtDecoder sourceTestDecoder(
                com.scrooge.crm.clientmanagement.infrastructure.config.CognitoProperties properties) throws Exception {
            return com.scrooge.crm.clientmanagement.infrastructure.cognito.OutreachTestTokens.decoder(properties);
        }
    }
    @Autowired org.springframework.test.web.servlet.assertj.MockMvcTester mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired DataSource dataSource;
    @Autowired PlatformTransactionManager manager;
    @Autowired ObjectMapper mapper;
    @Autowired ClientRepository clients;
    @Autowired AccountRepository accounts;
    private static final Instant NOW = Instant.parse("2026-10-21T00:00:00Z");
    private static final AtomicInteger PHONES = new AtomicInteger(10000000);
    private final MutableClock clock = new MutableClock();
    private JdbcOutreachSnapshotStore store;
    private String entity;
    private final String caller = "outreach-machine";

    @BeforeEach
    void prepare() {
        assertThat(jdbc.queryForObject("SHOW server_version_num",String.class)).isEqualTo("170007");
        clock.now = NOW;
        store = new JdbcOutreachSnapshotStore(jdbc, manager, clock, mapper);
        entity = "source-" + UUID.randomUUID();
    }

    @Test
    void capturesZeroDepositsMixedStatusesAndBothEntityAndClientFilters() {
        UUID id = client(entity).clientId().value();
        account(id, entity, "Savings", "Active", "0.0000", false);
        account(id, entity, "Business", "Dormant", "0.0000", false);
        Account positive = account(id, entity, "Checking", "Inactive", "2500.5000", false);
        account(id, entity, "DeletedType", "Active", "99999.0000", true);
        UUID other = client(entity).clientId().value();
        account(other, entity, "OtherClient", "Active", "8888.0000", false);
        client(id, "foreign-entity");
        account(id, "foreign-entity", "ForeignType", "Active", "7777.0000", false);
        var created = store.capture(entity, caller, UUID.randomUUID());
        var facts = facts(created.manifest().snapshotId(), id);
        assertThat(facts.activeAccountCount()).isEqualTo(3);
        assertThat(facts.accountTypes()).containsExactly("Business", "Checking", "Savings");
        assertThat(facts.totalInitialDeposit()).isEqualTo("2500.5000");
        assertThat(facts.relationshipStart()).isEqualTo(LocalDate.of(2026, 9, 16));
        assertThat(facts.verificationStatus()).isEqualTo("UNVERIFIED");
        jdbc.update("UPDATE bank_account SET account_status = 'Frozen' WHERE account_id = ?", positive.accountId());
        var next = store.capture(entity, caller, UUID.randomUUID());
        assertThat(facts(next.manifest().snapshotId(), id).activeAccountCount()).isEqualTo(3);
        jdbc.update("UPDATE bank_account SET deleted_at = ? WHERE account_id = ?",
                OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC), positive.accountId());
        var deleted = store.capture(entity, caller, UUID.randomUUID());
        assertThat(facts(deleted.manifest().snapshotId(), id).activeAccountCount()).isEqualTo(2);
        assertThat(facts(deleted.manifest().snapshotId(), id).totalInitialDeposit()).isEqualTo("0.0000");
        assertThat(facts(deleted.manifest().snapshotId(), id).accountTypes()).containsExactly("Business", "Savings");
        assertThat(facts(deleted.manifest().snapshotId(), id).clientLifecycle()).isEqualTo("INACTIVE");
    }

    @Test
    void validZeroAndNoAccountsAreDistinctAndLargeSumsRemainExact() {
        UUID empty = client(entity).clientId().value();
        UUID zero = client(entity).clientId().value();
        UUID large = client(entity).clientId().value();
        account(zero, entity, "LongCustomAccountTypeOverTwentyChars", "Inactive", "0.0000", false);
        account(large, entity, "Savings", "Active", "999999999999999.9999", false);
        account(large, entity, "Checking", "Inactive", "999999999999999.9999", false);
        UUID snapshot = store.capture(entity, caller, UUID.randomUUID()).manifest().snapshotId();
        assertThat(facts(snapshot, empty).activeAccountCount()).isZero();
        assertThat(facts(snapshot, empty).accountTypes()).isEmpty();
        assertThat(facts(snapshot, empty).totalInitialDeposit()).isEqualTo("0.0000");
        assertThat(facts(snapshot, zero).activeAccountCount()).isEqualTo(1);
        assertThat(facts(snapshot, zero).accountTypes()).containsExactly("LongCustomAccountTypeOverTwentyChars");
        assertThat(facts(snapshot, zero).totalInitialDeposit()).isEqualTo("0.0000");
        assertThat(facts(snapshot, large).totalInitialDeposit()).isEqualTo("1999999999999999.9998");
    }

    @Test
    void immutablePagingSurvivesReassignmentDeletionNewClientsAndAccountChanges() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 3; i++) ids.add(client(entity).clientId().value());
        var created = store.capture(entity, caller, UUID.randomUUID());
        UUID snapshot = created.manifest().snapshotId();
        var first = store.page(entity, caller, snapshot, null, 1);
        jdbc.update("UPDATE client SET owning_agent_id = 'new-agent' WHERE legal_entity_id = ?", entity);
        jdbc.update("UPDATE client SET lifecycle = 'DELETED', deleted_at = ? WHERE legal_entity_id = ? AND client_id = ?",
                OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC), entity, ids.getFirst());
        account(ids.get(1), entity, "Savings", "Active", "12000.0000", false);
        client(entity);
        List<OutreachSnapshot.ClientFacts> results = new ArrayList<>(first.items());
        var second = store.page(entity, caller, snapshot, UUID.fromString(first.nextCursor()), 1);
        results.addAll(second.items());
        var third = store.page(entity, caller, snapshot, UUID.fromString(second.nextCursor()), 1);
        results.addAll(third.items());
        assertThat(third.nextCursor()).isNull();
        List<UUID> ordered = new ArrayList<>(ids);
        ordered.sort((a, b) -> {
            int high = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
            return high != 0 ? high : Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits());
        });
        assertThat(results).extracting(OutreachSnapshot.ClientFacts::clientId).containsExactlyElementsOf(ordered);
        assertThat(results).extracting(OutreachSnapshot.ClientFacts::clientId).containsExactlyInAnyOrderElementsOf(ids);
        assertThat(results).allSatisfy(f -> {
            assertThat(f.owningAgentId()).isEqualTo("test-agent");
            assertThat(f.clientLifecycle()).isEqualTo("INACTIVE");
            assertThat(f.activeAccountCount()).isZero();
        });
        assertThat(store.page(entity, caller, snapshot, null, 1)).isEqualTo(first);
        var updated = store.capture(entity, caller, UUID.randomUUID());
        assertThat(updated.manifest().totalClients()).isEqualTo(4);
        assertThat(facts(updated.manifest().snapshotId(), ids.getFirst()).clientLifecycle()).isEqualTo("DELETED");
        assertThat(facts(updated.manifest().snapshotId(), ids.get(1)).activeAccountCount()).isEqualTo(1);
        assertThat(facts(updated.manifest().snapshotId(), ids.get(1)).owningAgentId()).isEqualTo("new-agent");
        String json = mapper.writeValueAsString(first);
        assertThat(json).doesNotContain("email", "phone", "address", "gender", "nric", "balance", "accountId");
    }

    @Test
    void zeroClientManifestAndTerminalPageAreValid() {
        var created = store.capture(entity, caller, UUID.randomUUID());
        assertThat(created.manifest().totalClients()).isZero();
        var page = store.page(entity, caller, created.manifest().snapshotId(), null, 100);
        assertThat(page.items()).isEmpty();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void responseLossReplaysExactManifestAndConcurrentSameKeyCreatesOnlyOneCapture() throws Exception {
        client(entity);
        UUID key = UUID.randomUUID();
        try (var executor = Executors.newFixedThreadPool(4)) {
            var start = new CountDownLatch(1);
            List<Future<OutreachSnapshot.Created>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) futures.add(executor.submit(() -> {
                start.await(); return store.capture(entity, caller, key);
            }));
            start.countDown();
            Set<UUID> snapshots = new HashSet<>();
            int fresh = 0;
            for (var future : futures) {
                var result = future.get(20, TimeUnit.SECONDS);
                snapshots.add(result.manifest().snapshotId());
                if (!result.replayed()) fresh++;
            }
            assertThat(snapshots).hasSize(1);
            assertThat(fresh).isEqualTo(1);
            var manifest = store.manifest(entity, caller, snapshots.iterator().next());
            clock.now = NOW.plusSeconds(10);
            var restarted = new JdbcOutreachSnapshotStore(jdbc, manager, clock, mapper);
            assertThat(restarted.capture(entity, caller, key).manifest()).isEqualTo(manifest);
            assertThat(receipts()).isEqualTo(1);
        }
    }

    @Test
    void exactExpiryCleanupAndMonthLaterRestartKeepPermanentKeyNonReuse() throws Exception {
        client(entity);
        UUID key = UUID.randomUUID();
        var manifest = store.capture(entity, caller, key).manifest();
        clock.now = manifest.expiresAt().minusNanos(1000);
        assertThat(store.capture(entity, caller, key).manifest()).isEqualTo(manifest);
        clock.now = manifest.expiresAt();
        expired(() -> store.manifest(entity, caller, manifest.snapshotId()));
        expired(() -> store.page(entity, caller, manifest.snapshotId(), null, 100));
        expired(() -> store.capture(entity, caller, key));
        assertThat(store.cleanExpiredPayloads()).isGreaterThanOrEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outreach_snapshot_client WHERE snapshot_id = ?",
                Integer.class, manifest.snapshotId())).isZero();
        clock.now = NOW.plus(Duration.ofDays(40));
        var restarted = new JdbcOutreachSnapshotStore(jdbc, manager, clock, mapper);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var a = executor.submit(() -> expired(() -> restarted.capture(entity, caller, key)));
            var b = executor.submit(() -> expired(() -> restarted.capture(entity, caller, key)));
            a.get(10, TimeUnit.SECONDS); b.get(10, TimeUnit.SECONDS);
        }
        assertThat(receipts()).isEqualTo(1);
        assertThat(store.capture(entity, caller, UUID.randomUUID()).manifest().snapshotId()).isNotEqualTo(manifest.snapshotId());
        assertThat(receipts()).isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_name = "
                + "'outreach_snapshot_receipt'", String.class)).doesNotContain("payload", "token", "client_id");
    }

    @Test
    void namespaceAndCursorChecksDoNotLeakForeignExportsAndSameKeyIsNamespaceScoped() {
        for (int i = 0; i < 2; i++) client(entity);
        UUID key = UUID.randomUUID();
        var manifest = store.capture(entity, caller, key).manifest();
        var page = store.page(entity, caller, manifest.snapshotId(), null, 1);
        notFound(() -> store.manifest("foreign", caller, manifest.snapshotId()));
        notFound(() -> store.page(entity, "other-caller", manifest.snapshotId(), null, 1));
        notFound(() -> store.manifest(entity, caller, UUID.randomUUID()));
        var other = store.capture(entity, "other-caller", key).manifest();
        assertThat(other.snapshotId()).isNotEqualTo(manifest.snapshotId());
        assertThatThrownBy(() -> store.page(entity, "other-caller", other.snapshotId(), UUID.fromString(page.nextCursor()), 1))
                .isInstanceOfSatisfying(SnapshotException.class, e -> assertThat(e.kind()).isEqualTo(SnapshotException.Kind.INVALID_REQUEST));
        clock.now = manifest.expiresAt();
        notFound(() -> store.manifest(entity, "other-caller", manifest.snapshotId()));
    }

    @Test
    void invalidSourceAndFailedMaterializationRollBackReceiptAndPermitFirstSuccessfulRetry() {
        UUID id = client(entity).clientId().value();
        UUID key = UUID.randomUUID();
        jdbc.update("UPDATE client SET date_of_birth = '2099-01-01' WHERE legal_entity_id = ?", entity);
        assertThatThrownBy(() -> store.capture(entity, caller, key)).isInstanceOfSatisfying(SnapshotException.class,
                e -> assertThat(e.kind()).isEqualTo(SnapshotException.Kind.INVALID_SOURCE));
        assertThat(receipts()).isZero();
        jdbc.update("UPDATE client SET date_of_birth = '1990-01-01' WHERE legal_entity_id = ?", entity);
        jdbc.execute("CREATE FUNCTION fail_snapshot_insert() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "RAISE EXCEPTION 'synthetic capture failure'; END $$");
        jdbc.execute("CREATE TRIGGER fail_snapshot BEFORE INSERT ON outreach_snapshot_client "
                + "FOR EACH ROW EXECUTE FUNCTION fail_snapshot_insert()");
        try {
            assertThatThrownBy(() -> store.capture(entity, caller, key)).isInstanceOf(DataAccessException.class);
            assertThat(receipts()).isZero();
        } finally {
            jdbc.execute("DROP TRIGGER fail_snapshot ON outreach_snapshot_client");
            jdbc.execute("DROP FUNCTION fail_snapshot_insert()");
        }
        assertThat(store.capture(entity, caller, key).replayed()).isFalse();
        assertThat(receipts()).isEqualTo(1);
    }

    @Test
    void actualReceiptLookupFailureCannotBeTreatedAsAnUnseenKey() {
        client(entity);
        UUID key = UUID.randomUUID();
        var original = store.capture(entity, caller, key).manifest();
        jdbc.execute("ALTER TABLE outreach_snapshot_receipt RENAME TO temporarily_unavailable_receipt");
        try {
            assertThatThrownBy(() -> store.capture(entity, caller, key)).isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> store.capture(entity, caller, UUID.randomUUID())).isInstanceOf(DataAccessException.class);
        } finally {
            jdbc.execute("ALTER TABLE temporarily_unavailable_receipt RENAME TO outreach_snapshot_receipt");
        }
        assertThat(receipts()).isEqualTo(1);
        assertThat(store.capture(entity, caller, key).manifest()).isEqualTo(original);
    }

    @Test
    void transactionStartFailureCommitsNothingAndSameKeyRetryAlsoReplaysAnExistingExport() {
        client(entity);
        UUID key = UUID.randomUUID();
        var failNextConnection = new java.util.concurrent.atomic.AtomicBoolean(true);
        var connectionFailure = new org.springframework.jdbc.datasource.DelegatingDataSource(dataSource) {
            @Override public Connection getConnection() throws java.sql.SQLException {
                if (failNextConnection.getAndSet(false)) throw new java.sql.SQLException("synthetic unavailable connection");
                return super.getConnection();
            }
        };
        var source = new JdbcOutreachSnapshotStore(new JdbcTemplate(connectionFailure),
                new org.springframework.jdbc.datasource.DataSourceTransactionManager(connectionFailure), clock, mapper);
        assertThatThrownBy(() -> source.capture(entity, caller, key))
                .isInstanceOf(org.springframework.transaction.CannotCreateTransactionException.class);
        assertThat(receipts()).isZero();
        assertThat(payloads()).isZero();
        var first = source.capture(entity, caller, key);
        assertThat(first.replayed()).isFalse();
        failNextConnection.set(true);
        assertThatThrownBy(() -> source.capture(entity, caller, key))
                .isInstanceOf(org.springframework.transaction.CannotCreateTransactionException.class);
        assertThat(source.capture(entity, caller, key).manifest()).isEqualTo(first.manifest());
        assertThat(receipts()).isEqualTo(1);
        assertThat(payloads()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT idempotency_key FROM outreach_snapshot_receipt WHERE snapshot_id = ?",
                UUID.class, first.manifest().snapshotId())).isEqualTo(key);
    }

    @Test
    void realTransactionDeadlineAfterMaterializationRollsBackAllRowsAndRetryUsesOriginalKey() {
        client(entity);
        UUID key = UUID.randomUUID();
        var delayOnce = new java.util.concurrent.atomic.AtomicBoolean(true);
        var delayed = new JdbcTemplate(dataSource) {
            @Override public int update(String sql, Object... args) {
                int rows = super.update(sql, args);
                if (sql.contains("INSERT INTO outreach_snapshot_client") && delayOnce.getAndSet(false)) {
                    assertThat(rows).isEqualTo(1); // The receipt AND payload exist inside the uncommitted transaction.
                    try { Thread.sleep(1200); }
                    catch (InterruptedException failure) { throw new IllegalStateException(failure); }
                }
                return rows;
            }
        };
        PlatformTransactionManager deadline = new PlatformTransactionManager() {
            @Override public org.springframework.transaction.TransactionStatus getTransaction(
                    org.springframework.transaction.TransactionDefinition definition) {
                var shortDeadline = new org.springframework.transaction.support.DefaultTransactionDefinition(definition);
                shortDeadline.setTimeout(1); // Exercise Spring's real deadline without waiting the production 30 seconds.
                return manager.getTransaction(shortDeadline);
            }
            @Override public void commit(org.springframework.transaction.TransactionStatus status) { manager.commit(status); }
            @Override public void rollback(org.springframework.transaction.TransactionStatus status) { manager.rollback(status); }
        };
        var source = new JdbcOutreachSnapshotStore(delayed, deadline, clock, mapper);
        assertThatThrownBy(() -> source.capture(entity, caller, key))
                .isInstanceOf(org.springframework.transaction.TransactionTimedOutException.class);
        assertThat(delayOnce.get()).as("timeout occurred after real payload insertion").isFalse();
        assertThat(receipts()).isZero();
        assertThat(payloads()).isZero();
        var created = store.capture(entity, caller, key);
        assertThat(created.replayed()).isFalse();
        assertThat(store.capture(entity, caller, key).manifest()).isEqualTo(created.manifest());
        assertThat(receipts()).isEqualTo(1);
        assertThat(payloads()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT idempotency_key FROM outreach_snapshot_receipt WHERE snapshot_id = ?",
                UUID.class, created.manifest().snapshotId())).isEqualTo(key);
    }

    private int payloads() {
        // Check payload rows independently of the receipt assertion, not through a join.
        return jdbc.queryForObject("SELECT count(*) FROM outreach_snapshot_client "
                + "WHERE payload ->> 'legalEntityId' = ?", Integer.class, entity);
    }

    @Test
    void repeatableReadCaptureExcludesConcurrentChangesDuringMaterialization() throws Exception {
        UUID id = client(entity).clientId().value();
        Account account = account(id, entity, "Savings", "Active", "10000.0000", false);
        jdbc.execute("CREATE FUNCTION block_snapshot_insert() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN "
                + "PERFORM pg_advisory_xact_lock(7654321); RETURN NEW; END $$");
        jdbc.execute("CREATE TRIGGER block_snapshot BEFORE INSERT ON outreach_snapshot_client "
                + "FOR EACH ROW EXECUTE FUNCTION block_snapshot_insert()");
        try (Connection blocker = dataSource.getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            blocker.createStatement().execute("SELECT pg_advisory_lock(7654321)");
            var capture = executor.submit(() -> store.capture(entity, caller, UUID.randomUUID()));
            try {
                long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (jdbc.queryForObject("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' "
                        + "AND objid = 7654321 AND NOT granted", Integer.class) == 0) {
                    if (System.nanoTime() > until) throw new AssertionError("capture did not reach barrier");
                    Thread.sleep(10);
                }
                jdbc.update("UPDATE bank_account SET initial_deposit = 20000 WHERE account_id = ?", account.accountId());
                jdbc.update("UPDATE client SET owning_agent_id = 'changed-during-capture' WHERE legal_entity_id = ?", entity);
                client(entity);
            } finally { blocker.createStatement().execute("SELECT pg_advisory_unlock(7654321)"); }
            var manifest = capture.get(15, TimeUnit.SECONDS).manifest();
            assertThat(manifest.totalClients()).isEqualTo(1);
            assertThat(facts(manifest.snapshotId(), id).totalInitialDeposit()).isEqualTo("10000.0000");
            assertThat(facts(manifest.snapshotId(), id).owningAgentId()).isEqualTo("test-agent");
        } finally {
            jdbc.execute("DROP TRIGGER block_snapshot ON outreach_snapshot_client");
            jdbc.execute("DROP FUNCTION block_snapshot_insert()");
        }
    }

    @Test
    void admittedPageUsesConsistentRowsWhenExpiryCleanupRunsConcurrently() throws Exception {
        client(entity);
        var manifest = store.capture(entity, caller, UUID.randomUUID()).manifest();
        clock.now = manifest.expiresAt().minusSeconds(1);
        var admitted = new CountDownLatch(1);
        var cleaned = new CountDownLatch(1);
        var barrierJdbc = new JdbcTemplate(dataSource) {
            @Override public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
                if (sql.contains("SELECT payload::text")) {
                    admitted.countDown();
                    try { if (!cleaned.await(10, TimeUnit.SECONDS)) throw new AssertionError("cleanup timed out"); }
                    catch (InterruptedException e) { throw new IllegalStateException(e); }
                }
                return super.query(sql, mapper, args);
            }
        };
        var reader = new JdbcOutreachSnapshotStore(barrierJdbc, manager, clock, mapper);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var read = executor.submit(() -> reader.page(entity, caller, manifest.snapshotId(), null, 100));
            try {
                assertThat(admitted.await(10, TimeUnit.SECONDS)).isTrue();
                clock.now = manifest.expiresAt();
                store.cleanExpiredPayloads();
            } finally { cleaned.countDown(); }
            assertThat(read.get(10, TimeUnit.SECONDS).items()).hasSize(1);
        }
        expired(() -> store.page(entity, caller, manifest.snapshotId(), null, 100));
    }

    @Test
    void serviceRequiresTrustedEntityAndBoundedPageSizesAndSourceConstraintsStayIntact() {
        var service = new OutreachSnapshotService(store, entity);
        var identity = new OutreachMachineIdentity(caller, entity);
        assertThatThrownBy(() -> service.create(new OutreachMachineIdentity(caller, "foreign"), UUID.randomUUID()))
                .isInstanceOf(ClientForbiddenException.class);
        for (int size : new int[]{0, -1, 501})
            assertThatThrownBy(() -> service.page(identity, UUID.randomUUID(), null, size))
                    .isInstanceOf(SnapshotException.class);
        UUID id = client(entity).clientId().value();
        Account account = account(id, entity, "Savings", "Inactive", "0.0000", false);
        assertThatThrownBy(() -> jdbc.update("UPDATE bank_account SET initial_deposit = -1 WHERE account_id = ?", account.accountId()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE bank_account SET initial_deposit = NULL WHERE account_id = ?", account.accountId()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM bank_account WHERE account_id = ?", account.accountId()))
                .isInstanceOf(DataAccessException.class);
    }

    @Test
    void signedMachineUsesRealHttpControllerServiceStorageAndProblemContracts() throws Exception {
        entity = "SG-TEST-ENTITY";
        client(entity);
        String base = "/internal/v1/outreach-client-snapshots";
        String bearer = "Bearer " + com.scrooge.crm.clientmanagement.infrastructure.cognito.OutreachTestTokens.token();
        UUID key = UUID.randomUUID();
        var created = mvc.post().uri(base).header("Authorization", bearer)
                .header("Idempotency-Key", key.toString()).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{}").exchange();
        assertThat(created).hasStatus(org.springframework.http.HttpStatus.CREATED);
        assertThat(created.getResponse().getHeader("Cache-Control")).contains("no-store");
        var manifest = mapper.readValue(created.getResponse().getContentAsString(), OutreachSnapshot.Manifest.class);
        var replay = mvc.post().uri(base).header("Authorization", bearer)
                .header("Idempotency-Key", key.toString()).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .content("{}").exchange();
        assertThat(replay).hasStatusOk();
        assertThat(replay.getResponse().getContentAsString()).isEqualTo(created.getResponse().getContentAsString());
        assertThat(mvc.get().uri(base + "/" + manifest.snapshotId()).header("Authorization", bearer).exchange()).hasStatusOk();
        var page = mvc.get().uri(base + "/" + manifest.snapshotId() + "/clients").header("Authorization", bearer).exchange();
        assertThat(page).hasStatusOk();
        assertThat(mapper.readValue(page.getResponse().getContentAsString(), OutreachSnapshot.Page.class).items()).hasSize(1);
        assertThat(page.getResponse().getContentAsString()).doesNotContain("email", "phone", "nric", "gender", "address");
        for (String query : new String[]{"?size=0", "?size=501", "?cursor=bad", "?cursor=" + UUID.randomUUID()})
            assertThat(mvc.get().uri(base + "/" + manifest.snapshotId() + "/clients" + query)
                    .header("Authorization", bearer).exchange()).hasStatus(org.springframework.http.HttpStatus.BAD_REQUEST);
        var foreign = store.capture("foreign-http", caller, UUID.randomUUID()).manifest();
        assertThat(mvc.get().uri(base + "/" + foreign.snapshotId()).header("Authorization", bearer).exchange())
                .hasStatus(org.springframework.http.HttpStatus.NOT_FOUND);
        clock.now = Instant.now().minus(Duration.ofHours(25));
        var old = store.capture(entity, caller, UUID.randomUUID()).manifest();
        var gone = mvc.get().uri(base + "/" + old.snapshotId()).header("Authorization", bearer).exchange();
        assertThat(gone).hasStatus(org.springframework.http.HttpStatus.GONE);
        assertThat(gone.getResponse().getContentAsString()).doesNotContain("Synthetic", "totalClients", "download");
        assertThat(gone.getResponse().getHeader("Content-Type")).contains("application/problem+json");
    }

    private OutreachSnapshot.ClientFacts facts(UUID snapshot, UUID id) {
        return store.page(entity, caller, snapshot, null, 500).items().stream()
                .filter(f -> f.clientId().equals(id)).findFirst().orElseThrow();
    }
    private int receipts() {
        return jdbc.queryForObject("SELECT count(*) FROM outreach_snapshot_receipt WHERE legal_entity_id = ?",
                Integer.class, entity);
    }
    private static void expired(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(SnapshotException.class,
                e -> assertThat(e.kind()).isEqualTo(SnapshotException.Kind.EXPIRED));
    }
    private static void notFound(Runnable operation) {
        assertThatThrownBy(operation::run).isInstanceOfSatisfying(SnapshotException.class,
                e -> assertThat(e.kind()).isEqualTo(SnapshotException.Kind.NOT_FOUND));
    }
    private Client client(String entity) { return client(UUID.randomUUID(), entity); }
    private Client client(UUID id, String entity) {
        var region = new SingaporeRegionPolicy("Singapore", "Singapore");
        var profile = new ClientProfile(PersonName.of("Synthetic", "firstName"), PersonName.of("Test", "lastName"),
                LocalDate.of(1990, 1, 1), Gender.FEMALE, new EmailAddress(UUID.randomUUID() + "@example.com"),
                new PhoneNumber("+65" + PHONES.incrementAndGet()),
                region.validate(new PostalAddress("1 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018989")));
        return clients.saveAndFlush(Client.create(new ClientId(id), entity, "test-agent", profile,
                Instant.parse("2026-09-15T20:00:00Z")));
    }
    private Account account(UUID client, String entity, String type, String status, String deposit, boolean deleted) {
        Account account = new Account(UUID.randomUUID(), client, entity, type, status,
                LocalDate.of(2026, 9, 16), new BigDecimal(deposit), "SGD", "SYNTHETIC",
                Instant.parse("2026-09-16T00:00:00Z"));
        if (deleted) account.delete(NOW);
        return accounts.saveAndFlush(account);
    }
    private static class MutableClock extends Clock {
        volatile Instant now = NOW;
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }
}
