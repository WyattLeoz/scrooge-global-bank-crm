package com.scrooge.crm.clientmanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.api.CorrelationIdFilter;
import com.scrooge.crm.clientmanagement.domain.client.Nric;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationCheck;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * GDPR erasure end to end in Client Management, on the real schema: an Admin erases a client who has a
 * profile edit, a note, a verification link, an onboarding document and emails. Afterwards no name,
 * email, phone, address or NRIC/FIN of theirs is left in any table, readable or encrypted; the tombstone,
 * the IDs-only CLIENT_ERASED audit and the client.erased event are there; another client is untouched;
 * and erasing again changes nothing.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
class ClientErasureIT {

    private static final UUID AGENT_ID = UUID.fromString("5b0f8f0e-3a9d-4a52-b2a5-0e7a1f4c9d11");
    private static final UUID ADMIN_ID = UUID.fromString("c3a1d7e2-61f4-4c9b-8e0d-2b6f5a7c8e90");
    private static final String WRITE = "client-management/clients.write";

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    @Autowired
    private MockMvcTester mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PayloadEncryptionPort encryption;

    @BeforeEach
    void signInAsAgent() {
        actAs(AGENT_ID, UserRole.AGENT);
    }

    @Test
    void erasureLeavesNoPersonalDataAndRunsOnce() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Person erased = new Person("Wilhelmina" + letters(suffix), "Fairweather", "wil-" + suffix + "@example.com",
            uniquePhone(), "77 Orchard Crescent", uniqueNric());
        Person kept = new Person("Bartholomew" + letters(suffix), "Kensington", "bart-" + suffix + "@example.com",
            uniquePhone(), "5 Keppel Terrace", uniqueNric());
        UUID clientId = createClient(erased);
        UUID otherId = createClient(kept);

        String newAddress = "99 Tanglin Crescent";
        assertThat(mvc.put().uri("/api/v1/clients/{id}", clientId).contentType(MediaType.APPLICATION_JSON)
            .content(profile(erased, newAddress, "\"recordVersion\": 0,")).header("X-CRM-User-Initiated", "true")
            .with(auth()).exchange()).hasStatusOk();
        String noteText = "Prefers calls after six; daughter " + erased.first() + " Jr studies abroad";
        assertThat(mvc.post().uri("/api/v1/clients/{id}/notes", clientId).contentType(MediaType.APPLICATION_JSON)
            .content("{\"body\": \"" + noteText + "\", \"remindOn\": \"2030-01-04\"}").with(auth()).exchange())
            .hasStatus(HttpStatus.CREATED);
        assertThat(mvc.post().uri("/api/v1/clients/{id}/notes", otherId).contentType(MediaType.APPLICATION_JSON)
            .content("{\"body\": \"Kept note\"}").with(auth()).exchange()).hasStatus(HttpStatus.CREATED);
        assertThat(mvc.post().uri("/api/v1/clients/{id}/verification-link", clientId).with(auth()).exchange())
            .hasStatusOk();
        jdbc.update("""
            INSERT INTO client_document (id, client_id, document_type, filename, mime_type, size_bytes,
                stored_s3_key, status, extraction_json, uploaded_at)
            VALUES (?, ?, 'ID_DOCUMENT', ?, 'image/png', 10, ?, 'READ', ?::jsonb, ?)
            """, UUID.randomUUID(), clientId, erased.last() + "-passport.png",
            "onboarding/" + clientId + "/x-id", "{\"fullName\": \"" + erased.first() + " " + erased.last() + "\"}",
            Timestamp.from(Instant.now()));
        String otherBefore = jdbc.queryForObject("SELECT c::text FROM client c WHERE client_id = ?", String.class, otherId);

        actAs(ADMIN_ID, UserRole.ADMIN);
        MvcTestResult first = erase(clientId);

        assertThat(first).hasStatusOk();
        assertThat(first).bodyJson().extractingPath("$.alreadyErased").isEqualTo(false);
        var row = jdbc.queryForMap("SELECT * FROM client WHERE client_id = ?", clientId);
        assertThat(row).containsEntry("lifecycle", "DELETED").containsEntry("first_name", "Erased")
            .containsEntry("email_normalized", "erased-" + clientId + "@erased.invalid");
        assertThat(row.get("erased_at")).isNotNull();
        assertThat(row.get("deleted_at")).isNotNull();
        assertThat(row.get("nric_hmac")).isNull();
        assertThat(row.get("nric_ciphertext")).isNull();
        assertThat(row.get("nric_last4")).isNull();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM client_note WHERE client_id = ?", Integer.class, clientId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM client_document WHERE client_id = ?", Integer.class, clientId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM client_verification_token WHERE client_id = ?", Integer.class, clientId)).isZero();

        List<String> secrets = List.of(erased.first(), erased.last(), erased.email(), erased.phone(),
            erased.address(), newAddress, erased.nric());
        assertThat(everyTextValue()).noneMatch(value -> containsAny(value, secrets));
        assertThat(decryptedValuesOf(clientId)).noneMatch(value -> containsAny(value, secrets));

        var audit = jdbc.queryForMap("SELECT actor_id, encryption_key_id, encrypted_change_data FROM audit_event "
            + "WHERE client_id = ? AND action = 'ERASE'", clientId);
        assertThat(audit).containsEntry("actor_id", ADMIN_ID.toString());
        assertThat(encryption.decrypt(new EncryptedPayload((String) audit.get("encryption_key_id"),
            (byte[]) audit.get("encrypted_change_data")))).isEqualTo("{\"clientId\":\"" + clientId + "\"}");
        var event = jdbc.queryForMap("SELECT payload::text AS payload, deduplication_key FROM business_event_outbox "
            + "WHERE event_type = 'client.erased' AND aggregate_id = ?", clientId);
        assertThat(event).containsEntry("deduplication_key", "client-erased:" + clientId);
        assertThat((String) event.get("payload")).contains(clientId.toString(), "\"legalEntityId\"", "\"erasedAt\"")
            .doesNotContain(erased.email(), erased.first());

        // The other client keeps everything.
        assertThat(jdbc.queryForObject("SELECT c::text FROM client c WHERE client_id = ?", String.class, otherId))
            .isEqualTo(otherBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM client_note WHERE client_id = ?", Integer.class, otherId)).isEqualTo(1);

        // Twice changes nothing: no second audit, event or edit.
        String snapshot = snapshotOf(clientId);
        MvcTestResult second = erase(clientId);
        assertThat(second).hasStatusOk();
        assertThat(second).bodyJson().extractingPath("$.alreadyErased").isEqualTo(true);
        assertThat(snapshotOf(clientId)).isEqualTo(snapshot);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_event WHERE client_id = ? AND action = 'ERASE'",
            Integer.class, clientId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM business_event_outbox WHERE aggregate_id = ?",
            Integer.class, clientId)).isEqualTo(1);
    }

    @Test
    void onlyAnAdminMayErase() throws Exception {
        UUID clientId = createClient(new Person("Agnes", "Holloway", "agnes-" + UUID.randomUUID().toString()
            .substring(0, 8) + "@example.com", uniquePhone(), "3 Jurong Lane", uniqueNric()));

        assertThat(erase(clientId)).hasStatus(HttpStatus.FORBIDDEN);
        assertThat(jdbc.queryForObject("SELECT erased_at FROM client WHERE client_id = ?", Timestamp.class, clientId))
            .isNull();
    }

    @Test
    void anUnknownClientIsNotFound() {
        actAs(ADMIN_ID, UserRole.ADMIN);
        assertThat(erase(UUID.randomUUID())).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void auditEventsStayAppendOnlyOutsideAnErasure() throws Exception {
        UUID clientId = createClient(new Person("Cornelius", "Abernathy", "cor-" + UUID.randomUUID().toString()
            .substring(0, 8) + "@example.com", uniquePhone(), "8 Sentosa Gateway", uniqueNric()));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
            "UPDATE audit_event SET encryption_key_id = 'x' WHERE client_id = ?", clientId))
            .hasMessageContaining("append-only");
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update(
            "DELETE FROM audit_event WHERE client_id = ?", clientId))
            .hasMessageContaining("append-only");
    }

    private record Person(String first, String last, String email, String phone, String address, String nric) {
    }

    private MvcTestResult erase(UUID clientId) {
        return mvc.post().uri("/api/v1/clients/{id}/erasure", clientId)
            .header(CorrelationIdFilter.HEADER, "corr-erase")
            .with(auth()).exchange();
    }

    private void actAs(UUID userId, UserRole role) {
        when(authorizationPort.check(any(AuthorizationCheck.class))).thenReturn(new AuthorizationDecision(true,
            userId, role, UserAccountStatus.ACTIVE, null, Instant.now()));
    }

    private UUID createClient(Person person) throws Exception {
        var created = mvc.post().uri("/api/v1/clients").contentType(MediaType.APPLICATION_JSON)
            .content(profile(person, person.address(), "\"nric\": \"" + person.nric() + "\","))
            .header("X-CRM-User-Initiated", "true").with(auth()).exchange();
        assertThat(created).hasStatus(HttpStatus.CREATED);
        return UUID.fromString(created.getResponse().getContentAsString()
            .replaceAll("(?s).*\"clientId\"\\s*:\\s*\"([0-9a-f-]{36})\".*", "$1"));
    }

    private static String profile(Person person, String address, String extra) {
        return """
            {%s "firstName": "%s", "lastName": "%s", "dateOfBirth": "1985-03-02", "gender": "Female",
             "email": "%s", "phoneNumber": "%s", "address": "%s", "city": "Singapore",
             "state": "Singapore", "country": "Singapore", "postalCode": "238801"}
            """.formatted(extra, person.first(), person.last(), person.email(), person.phone(), address);
    }

    /** Every value of every table in the schema, as text (bytea shows as hex, so ciphertext can't match). */
    private List<String> everyTextValue() {
        List<String> values = new ArrayList<>();
        for (String table : jdbc.queryForList("""
            SELECT table_name FROM information_schema.tables
            WHERE table_schema = current_schema() AND table_type = 'BASE TABLE'
              AND table_name NOT LIKE 'flyway%'""", String.class)) {
            values.addAll(jdbc.queryForList("SELECT t::text FROM \"" + table + "\" t", String.class));
        }
        return values;
    }

    /** The client's encrypted audit values and email addresses, decrypted. */
    private List<String> decryptedValuesOf(UUID clientId) {
        List<String> values = new ArrayList<>();
        jdbc.query("SELECT encryption_key_id, encrypted_change_data FROM audit_event WHERE client_id = ?",
            rs -> {
                values.add(encryption.decrypt(new EncryptedPayload(rs.getString(1), rs.getBytes(2))));
            }, clientId);
        jdbc.query("""
            SELECT r.encryption_key_id, r.encrypted_address FROM email_recipient r
            JOIN email_event e ON e.event_id = r.email_event_id WHERE e.client_id = ?""",
            rs -> {
                values.add(encryption.decrypt(new EncryptedPayload(rs.getString(1), rs.getBytes(2))));
            }, clientId);
        assertThat(values).isNotEmpty();
        return values;
    }

    private String snapshotOf(UUID clientId) {
        return jdbc.queryForObject("SELECT c::text FROM client c WHERE client_id = ?", String.class, clientId)
            + jdbc.queryForList("SELECT e::text FROM audit_event e WHERE client_id = ? ORDER BY event_id",
                String.class, clientId)
            + jdbc.queryForList("""
                SELECT r::text FROM email_recipient r JOIN email_event e ON e.event_id = r.email_event_id
                WHERE e.client_id = ? ORDER BY r.recipient_id""", String.class, clientId);
    }

    private static boolean containsAny(String value, List<String> secrets) {
        String lower = value.toLowerCase(Locale.ROOT);
        return secrets.stream().anyMatch(secret -> lower.contains(secret.toLowerCase(Locale.ROOT)));
    }

    /** A name part no other test will use: letters only, from a random suffix. */
    private static String letters(String suffix) {
        StringBuilder out = new StringBuilder();
        for (char c : suffix.toCharArray()) {
            out.append((char) ('a' + Character.digit(c, 16)));
        }
        return out.toString();
    }

    private static String uniquePhone() {
        return "+659" + String.format("%07d", (int) (Math.random() * 10_000_000));
    }

    private static String uniqueNric() {
        String digits = String.format("%07d", (int) (Math.random() * 10_000_000));
        for (char letter = 'A'; letter <= 'Z'; letter++) {
            if (Nric.isValid("S" + digits + letter)) {
                return "S" + digits + letter;
            }
        }
        throw new IllegalStateException("no check letter");
    }

    private static RequestPostProcessor auth() {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity("erasure-user", "jti-erasure", Instant.parse("2026-09-18T06:00:00Z"),
                "test-frontend-client", Set.of(WRITE)),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + WRITE))
        ));
    }
}
