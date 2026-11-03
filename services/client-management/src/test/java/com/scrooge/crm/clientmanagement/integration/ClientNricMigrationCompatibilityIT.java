package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * V33 and V34 are additive: clients and documents written at V32 survive with no NRIC/FIN, the
 * previous release's insert and update statements (the columns its entities map, and nothing else)
 * still work afterwards, the new checks keep the four NRIC columns together and well formed, and the
 * unique index is built concurrently, left valid, and ignores rows without a hash.
 */
@Testcontainers(disabledWithoutDocker = true)
class ClientNricMigrationCompatibilityIT {

    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String HMAC = "ab".repeat(32);

    @Test
    void theNricColumnsArriveWithoutBreakingThePreviousRelease() throws Exception {
        var database = ScratchDatabase.create("client_nric_upgrade");
        var source = new DriverManagerDataSource(database.url(), database.username(), database.password());
        FluentConfiguration configuration = Flyway.configure().dataSource(source).defaultSchema("client_management")
            .schemas("client_management").locations("classpath:db/migration/client-management")
            .configuration(Map.of("flyway.postgresql.transactional.lock", "false"));
        configuration.target("32").load().migrate();
        var jdbc = new JdbcTemplate(new DriverManagerDataSource(database.url() + "?currentSchema=client_management",
            database.username(), database.password()));

        Instant at = Instant.parse("2026-11-02T01:00:00Z");
        UUID before = previousReleaseInsertsClient(jdbc, "before@example.com", "+6581000001", at);
        UUID document = previousReleaseInsertsDocument(jdbc, before, at);

        // Up to V34 only: V39 needs an NRIC/FIN on every live client (ClientNricRequiredMigrationIT).
        configuration.target("34").load().migrate();

        assertThat(jdbc.queryForObject("SELECT max(version::int) FROM flyway_schema_history WHERE version IS NOT NULL",
            Integer.class)).isEqualTo(34);
        assertThat(jdbc.queryForMap("SELECT nric_ciphertext, nric_key_id, nric_hmac, nric_last4 FROM client WHERE client_id = ?",
            before)).containsEntry("nric_ciphertext", null).containsEntry("nric_hmac", null).containsEntry("nric_last4", null);
        assertThat(jdbc.queryForMap("""
            SELECT identity_number_hmac, identity_number_last4, identity_number_status FROM client_document WHERE id = ?
            """, document)).containsEntry("identity_number_status", null).containsEntry("identity_number_hmac", null);

        // The previous release keeps working after the upgrade, and two clients without an NRIC/FIN coexist.
        previousReleaseUpdatesClient(jdbc, before, at.plusSeconds(60));
        UUID after = previousReleaseInsertsClient(jdbc, "after@example.com", "+6581000002", at.plusSeconds(61));
        UUID afterDocument = previousReleaseInsertsDocument(jdbc, after, at.plusSeconds(62));
        jdbc.update("UPDATE client_document SET status = 'READ', extraction_json = '{\"kind\":\"ID_CARD\"}'::jsonb WHERE id = ?",
            afterDocument);
        previousReleaseSoftDeletesClient(jdbc, after, at.plusSeconds(63));

        // This release's values are accepted.
        jdbc.update("""
            UPDATE client SET nric_ciphertext = ?, nric_key_id = 'dev-v1', nric_hmac = ?, nric_last4 = '567D'
            WHERE client_id = ?""", new byte[] {1, 2, 3}, HMAC, before);
        jdbc.update("""
            UPDATE client_document SET identity_number_status = 'READ', identity_number_hmac = ?,
                identity_number_last4 = '567D' WHERE id = ?""", HMAC, document);
        jdbc.update("UPDATE client_document SET identity_number_status = 'INVALID_CHECKSUM' WHERE id = ?", afterDocument);
        previousReleaseUpdatesClient(jdbc, before, at.plusSeconds(120));
        assertThat(jdbc.queryForObject("SELECT nric_hmac FROM client WHERE client_id = ?", String.class, before))
            .isEqualTo(HMAC);

        // And the new checks and the index refuse what they should.
        assertThatThrownBy(() -> jdbc.update("UPDATE client SET nric_hmac = NULL WHERE client_id = ?", before))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE client SET nric_hmac = ? WHERE client_id = ?", "AB".repeat(32), before))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("UPDATE client SET nric_last4 = 'S567' WHERE client_id = ?", before))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("""
            UPDATE client SET nric_ciphertext = ?, nric_key_id = 'dev-v1', nric_hmac = ?, nric_last4 = '567D'
            WHERE client_id = ?""", new byte[] {4}, HMAC, after))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE client_document SET identity_number_status = 'NONE' WHERE id = ?", afterDocument))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE client_document SET identity_number_hmac = ?, identity_number_last4 = '567D' WHERE id = ?",
            HMAC, afterDocument))
            .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
            "UPDATE client_document SET identity_number_last4 = NULL WHERE id = ?", document))
            .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(jdbc.queryForObject("""
            SELECT i.indisvalid AND i.indisunique FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid
            WHERE c.relname = 'uq_client_entity_nric'""", Boolean.class)).isTrue();
    }

    /** The columns the previous release's {@code Client} maps, as Hibernate inserts them. */
    private static UUID previousReleaseInsertsClient(JdbcTemplate jdbc, String email, String phone, Instant at) {
        UUID clientId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client (record_id, client_id, legal_entity_id, owning_agent_id, first_name, last_name,
                date_of_birth, gender, email_normalized, phone_canonical, address, city, state, country, postal_code,
                lifecycle, verification_status, verified_by, verified_at, verified_profile_version, created_at,
                updated_at, deleted_at, record_version)
            VALUES (?, ?, ?, 'agent-1', 'Jane', 'Tan', DATE '1990-01-15', 'FEMALE', ?, ?, '10 Marina Boulevard',
                'Singapore', 'Singapore', 'Singapore', '018983', 'INACTIVE', 'UNVERIFIED', NULL, NULL, NULL, ?, ?, NULL, 0)
            """, UUID.randomUUID(), clientId, ENTITY, email, phone, Timestamp.from(at), Timestamp.from(at));
        return clientId;
    }

    private static void previousReleaseUpdatesClient(JdbcTemplate jdbc, UUID clientId, Instant at) {
        jdbc.update("""
            UPDATE client SET owning_agent_id = 'agent-1', first_name = 'Jane', last_name = 'Lim',
                date_of_birth = DATE '1990-01-15', gender = 'FEMALE', address = '11 Marina Boulevard', city = 'Singapore',
                state = 'Singapore', country = 'Singapore', postal_code = '018983', lifecycle = 'INACTIVE',
                verification_status = 'UNVERIFIED', verified_by = NULL, verified_at = NULL,
                verified_profile_version = NULL, updated_at = ?, deleted_at = NULL, record_version = record_version + 1
            WHERE client_id = ?""", Timestamp.from(at), clientId);
    }

    private static void previousReleaseSoftDeletesClient(JdbcTemplate jdbc, UUID clientId, Instant at) {
        jdbc.update("""
            UPDATE client SET lifecycle = 'DELETED', deleted_at = ?, updated_at = ?, record_version = record_version + 1
            WHERE client_id = ?""", Timestamp.from(at), Timestamp.from(at), clientId);
    }

    /** The columns the previous release's {@code ClientDocument} maps. */
    private static UUID previousReleaseInsertsDocument(JdbcTemplate jdbc, UUID clientId, Instant at) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO client_document (id, client_id, document_type, filename, mime_type, size_bytes, stored_s3_key,
                status, extraction_json, check_results_json, uploaded_at)
            VALUES (?, ?, 'ID_DOCUMENT', 'id.png', 'image/png', 10, ?, 'PENDING', NULL, NULL, ?)""",
            id, clientId, "onboarding/" + clientId + "/id", Timestamp.from(at));
        return id;
    }
}
