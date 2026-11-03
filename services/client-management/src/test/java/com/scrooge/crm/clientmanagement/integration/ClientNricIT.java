package com.scrooge.crm.clientmanagement.integration;

import com.scrooge.crm.clientmanagement.support.TestClients;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.Nric;
import com.scrooge.crm.clientmanagement.domain.client.NricProtectionPort;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientDocument;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientDocumentRepository;
import com.scrooge.crm.clientmanagement.domain.onboarding.ClientOnboardingService;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingQueueMessage;
import com.scrooge.crm.clientmanagement.domain.security.AccessTokenIdentity;
import com.scrooge.crm.clientmanagement.domain.security.AuthorizationDecision;
import com.scrooge.crm.clientmanagement.domain.security.CurrentUserAuthorizationPort;
import com.scrooge.crm.clientmanagement.domain.security.UserAccountStatus;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import com.scrooge.crm.clientmanagement.infrastructure.security.NricProtector;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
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
 * NRIC/FIN end to end against PostgreSQL: what the client row and the identity document hold, what
 * the API, the audit record and the log show, and the uniqueness the V34 index enforces.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@SharedDatabase
@ExtendWith(OutputCaptureExtension.class)
class ClientNricIT {

    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final String NRIC = "S1234567D";

    @MockitoBean
    private CurrentUserAuthorizationPort authorizationPort;

    private final MockMvcTester mvc;
    private final ClientRepository clients;
    private final ClientDocumentRepository documents;
    private final ClientOnboardingService onboarding;
    private final PayloadEncryptionPort encryption;
    private final NricProtectionPort nricProtection;
    private final JdbcTemplate jdbc;

    @Autowired
    ClientNricIT(
        MockMvcTester mvc,
        ClientRepository clients,
        ClientDocumentRepository documents,
        ClientOnboardingService onboarding,
        PayloadEncryptionPort encryption,
        NricProtectionPort nricProtection,
        JdbcTemplate jdbc
    ) {
        this.mvc = mvc;
        this.clients = clients;
        this.documents = documents;
        this.onboarding = onboarding;
        this.encryption = encryption;
        this.nricProtection = nricProtection;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void cleanDatabase() {
        jdbc.update("DELETE FROM audit_outbox");
        jdbc.update("DELETE FROM email_outbox");
        jdbc.update("DELETE FROM authorization_audit_outbox");
        jdbc.execute("ALTER TABLE audit_event DISABLE TRIGGER audit_event_append_only");
        jdbc.execute("ALTER TABLE email_recipient DISABLE TRIGGER email_recipient_append_only");
        jdbc.execute("ALTER TABLE email_event DISABLE TRIGGER email_event_append_only");
        try {
            jdbc.execute("TRUNCATE TABLE audit_event, email_recipient, email_event CASCADE");
        } finally {
            jdbc.execute("ALTER TABLE audit_event ENABLE TRIGGER audit_event_append_only");
            jdbc.execute("ALTER TABLE email_recipient ENABLE TRIGGER email_recipient_append_only");
            jdbc.execute("ALTER TABLE email_event ENABLE TRIGGER email_event_append_only");
        }
        jdbc.update("DELETE FROM client_document");
        clients.deleteAll();

        when(authorizationPort.check(any())).thenReturn(new AuthorizationDecision(
            true, AGENT_USER_ID, UserRole.AGENT, UserAccountStatus.ACTIVE, null, Instant.parse("2026-09-18T06:00:00Z")));
    }

    @Test
    void theRowHoldsCiphertextHashAndLastFourOnlyAndTheApiOnlyTheMask(CapturedOutput output) throws Exception {
        MvcTestResult created = create("jane.tan@example.com", "+6581234567", " s1234567d ");

        assertThat(created).hasStatus(HttpStatus.CREATED);
        assertThat(created).bodyJson().extractingPath("$.nricMasked").asString().isEqualTo("*****567D");
        assertThat(created.getResponse().getContentAsString()).doesNotContain(NRIC).doesNotContain("\"nric\"");
        UUID clientId = clientId(created);

        Map<String, Object> row = jdbc.queryForMap(
            "SELECT nric_ciphertext, nric_key_id, nric_hmac, nric_last4 FROM client WHERE client_id = ?", clientId);
        assertThat(row.get("nric_hmac")).isEqualTo(nricProtection.indexHash(Nric.of(NRIC), LEGAL_ENTITY_ID));
        assertThat(row.get("nric_last4")).isEqualTo("567D");
        byte[] ciphertext = (byte[]) row.get("nric_ciphertext");
        assertThat(new String(ciphertext, StandardCharsets.ISO_8859_1)).doesNotContain(NRIC);
        // The ciphertext is the NRIC/FIN, bound to this row: it decrypts with this client's AAD only.
        EncryptedPayload sealed = new EncryptedPayload((String) row.get("nric_key_id"), ciphertext);
        assertThat(new String(encryption.decryptBytes(sealed, NricProtector.aad(LEGAL_ENTITY_ID, clientId)),
            StandardCharsets.UTF_8)).isEqualTo(NRIC);
        assertThatThrownBy(() -> encryption.decryptBytes(sealed, NricProtector.aad(LEGAL_ENTITY_ID, UUID.randomUUID())))
            .isInstanceOf(IllegalStateException.class);

        // No text column of the client row holds the number.
        String rowText = jdbc.queryForObject(
            "SELECT row_to_json(c)::text FROM (SELECT * FROM client WHERE client_id = ?) c", String.class, clientId);
        assertThat(rowText).doesNotContain("1234567D");

        // The create audit record carries the mask, before and after.
        byte[] audit = jdbc.queryForObject(
            "SELECT encrypted_change_data FROM audit_event WHERE client_id = ? AND action = 'CREATE'", byte[].class, clientId);
        String change = encryption.decrypt(new EncryptedPayload(
            jdbc.queryForObject("SELECT encryption_key_id FROM audit_event WHERE client_id = ? AND action = 'CREATE'",
                String.class, clientId), audit));
        assertThat(change).contains("{\"attribute\":\"nric\",\"before\":null,\"after\":\"*****567D\"}")
            .doesNotContain("1234567D");

        // The detail and the list show the mask.
        var detail = mvc.get().uri("/api/v1/clients/" + clientId).with(agent("client-management/clients.read")).exchange();
        assertThat(detail).bodyJson().extractingPath("$.nricMasked").asString().isEqualTo("*****567D");
        var list = mvc.get().uri("/api/v1/clients").with(agent("client-management/clients.read")).exchange();
        assertThat(list).bodyJson().extractingPath("$.items[0].nricMasked").asString().isEqualTo("*****567D");
        assertThat(list.getResponse().getContentAsString()).doesNotContain("1234567D");

        assertThat(output.getAll()).doesNotContain("1234567D");
    }

    @Test
    void aDuplicateNricInTheLegalEntityIsAConflictEvenAfterTheFirstClientIsDeleted(CapturedOutput output) throws Exception {
        UUID first = clientId(create("first@example.com", "+6581110001", NRIC));

        MvcTestResult duplicate = create("second@example.com", "+6581110002", "S 1234567 D");
        assertThat(duplicate).hasStatus(HttpStatus.CONFLICT);
        assertThat(duplicate).bodyJson().extractingPath("$.detail").asString()
            .isEqualTo("a client with this NRIC/FIN already exists in this legal entity");
        assertThat(duplicate.getResponse().getContentAsString()).doesNotContain("1234567D");

        var deleted = mvc.delete().uri("/api/v1/clients/" + first)
            .header("X-CRM-User-Initiated", "true").with(agent("client-management/clients.write")).exchange();
        assertThat(deleted).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(create("third@example.com", "+6581110003", NRIC)).hasStatus(HttpStatus.CONFLICT);

        assertThat(output.getAll()).doesNotContain("1234567D");
    }

    @Test
    void aMissingOrInvalidNricIsRejectedWithoutEchoingIt(CapturedOutput output) throws Exception {
        MvcTestResult missing = create("missing@example.com", "+6581110004", null);
        assertThat(missing).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(missing).bodyJson().extractingPath("$.errors[0].field").asString().isEqualTo("nric");

        MvcTestResult invalid = create("invalid@example.com", "+6581110005", "S1234567A");
        assertThat(invalid).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(invalid).bodyJson().extractingPath("$.errors[0].message").asString()
            .isEqualTo("nric must be a valid NRIC or FIN");
        assertThat(invalid.getResponse().getContentAsString()).doesNotContain("1234567A");
        assertThat(clients.count()).isZero();
        assertThat(output.getAll()).doesNotContain("1234567A");
    }

    @Test
    void anEditKeepsTheNricUnlessANewOneIsGivenAndAuditsOnlyMasks() throws Exception {
        UUID clientId = clientId(create("edit@example.com", "+6581110006", NRIC));
        long version = clients.findByClientId(clientId).orElseThrow().recordVersion();

        var kept = update(clientId, version, "11 Marina Boulevard", null);
        assertThat(kept).hasStatus(HttpStatus.OK);
        assertThat(kept).bodyJson().extractingPath("$.nricMasked").asString().isEqualTo("*****567D");

        var changed = update(clientId, version + 1, "11 Marina Boulevard", "T1234567J");
        assertThat(changed).hasStatus(HttpStatus.OK);
        assertThat(changed).bodyJson().extractingPath("$.nricMasked").asString().isEqualTo("*****567J");

        byte[] audit = jdbc.queryForObject("""
            SELECT encrypted_change_data FROM audit_event
            WHERE client_id = ? AND action = 'UPDATE' ORDER BY occurred_at DESC, event_id LIMIT 1
            """, byte[].class, clientId);
        String keyId = jdbc.queryForObject(
            "SELECT encryption_key_id FROM audit_event WHERE client_id = ? AND action = 'UPDATE' LIMIT 1", String.class, clientId);
        List<String> changes = List.of(encryption.decrypt(new EncryptedPayload(keyId, audit)));
        assertThat(changes.getFirst())
            .contains("{\"attribute\":\"nric\",\"before\":\"*****567D\",\"after\":\"*****567J\"}")
            .doesNotContain("1234567");
    }

    @Test
    void theUniqueIndexCatchesTwoRowsWithTheSameHashThatGotPastTheCheck() {
        clients.saveAndFlush(clientWithNric("race-one@example.com", "+6581110007"));

        assertThatThrownBy(() -> clients.saveAndFlush(clientWithNric("race-two@example.com", "+6581110008")))
            .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void theIdentityDocumentKeepsOnlyAHashAndAMatchingNumberAutoApproves() throws Exception {
        UUID matching = clientId(create("alice.tan@example.com", "+6581110009", NRIC));
        readDocuments(matching, NRIC, "READ");

        ClientDocument idDoc = idDocument(matching);
        assertThat(jdbc.queryForMap("""
            SELECT identity_number_status, identity_number_hmac, identity_number_last4
            FROM client_document WHERE client_id = ? AND document_type = 'ID_DOCUMENT'
            """, matching)).containsEntry("identity_number_status", "READ")
            .containsEntry("identity_number_hmac", clients.findByClientId(matching).orElseThrow().nricHmac())
            .containsEntry("identity_number_last4", "567D");
        assertThat(jdbc.queryForObject(
            "SELECT string_agg(row_to_json(d)::text, '') FROM client_document d WHERE client_id = ?", String.class, matching))
            .doesNotContain("1234567D");
        assertThat(idDoc.checkResultsJson()).contains("*****567D matches the client's record");
        assertThat(clients.findByClientId(matching).orElseThrow().verificationStatus()).isEqualTo(VerificationStatus.APPROVED);

        UUID different = clientId(create("bob.lee@example.com", "+6581110010", "T1234567J"));
        readDocuments(different, NRIC, "READ");
        assertThat(idDocument(different).checkResultsJson())
            .contains("The document shows *****567D, the client's record *****567J");
        assertThat(clients.findByClientId(different).orElseThrow().verificationStatus())
            .isEqualTo(VerificationStatus.MANUAL_REVIEW_REQUIRED);

        UUID unread = clientId(create("carol.ng@example.com", "+6581110011", "F1234567N"));
        readDocuments(unread, null, "NOT_FOUND");
        assertThat(idDocument(unread).identityNumberHmac()).isNull();
        assertThat(clients.findByClientId(unread).orElseThrow().verificationStatus())
            .isEqualTo(VerificationStatus.MANUAL_REVIEW_REQUIRED);
    }

    private void readDocuments(UUID clientId, String number, String numberStatus) {
        Client client = clients.findByClientId(clientId).orElseThrow();
        client.markProcessing(Instant.now());
        clients.saveAndFlush(client);
        String idKey = "onboarding/" + clientId + "/id";
        String addressKey = "onboarding/" + clientId + "/addr";
        documents.saveAndFlush(new ClientDocument(UUID.randomUUID(), clientId, "ID_DOCUMENT", "id.png", "image/png", 10,
            idKey, "PENDING", Instant.now()));
        documents.saveAndFlush(new ClientDocument(UUID.randomUUID(), clientId, "PROOF_OF_ADDRESS", "bill.pdf",
            "application/pdf", 10, addressKey, "PENDING", Instant.now()));
        String name = client.firstName() + " " + client.lastName();
        onboarding.applyReading(new OnboardingQueueMessage("r1", idKey, "READ", """
            {"kind": "ID_CARD", "names": ["%s"], "dateOfBirth": "1990-01-15", "warnings": []}""".formatted(name),
            number, numberStatus));
        onboarding.applyReading(new OnboardingQueueMessage("r2", addressKey, "READ", """
            {"kind": "UTILITY_BILL", "names": ["%s"], "address": "10 Marina Boulevard, Tower 2, Singapore 018983",
             "issueDate": "%s", "warnings": []}""".formatted(name, LocalDate.now().minusDays(10)), number, numberStatus));
    }

    private ClientDocument idDocument(UUID clientId) {
        return documents.findByClientIdOrderByUploadedAtDesc(clientId).stream()
            .filter(d -> "ID_DOCUMENT".equals(d.documentType()))
            .findFirst()
            .orElseThrow();
    }

    private Client clientWithNric(String email, String phone) {
        ClientId clientId = ClientId.generate();
        Client client = TestClients.create(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), new ClientProfile(
            new PersonName("Race"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress(email), new PhoneNumber(phone),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")), Instant.now());
        client.recordNric(nricProtection.protect(Nric.of("G1234567X"), LEGAL_ENTITY_ID, clientId.value()));
        return client;
    }

    private MvcTestResult create(String email, String phone, String nric) {
        String nricField = nric == null ? "" : ",\n  \"nric\": \"" + nric + "\"";
        String names = switch (email.substring(0, email.indexOf('@'))) {
            case "alice.tan" -> "\"firstName\": \"Alice\", \"lastName\": \"Tan\"";
            case "bob.lee" -> "\"firstName\": \"Bob\", \"lastName\": \"Lee\"";
            case "carol.ng" -> "\"firstName\": \"Carol\", \"lastName\": \"Ng\"";
            default -> "\"firstName\": \"Jane\", \"lastName\": \"Tan\"";
        };
        String body = """
            {
              %s,
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "%s",
              "phoneNumber": "%s",
              "address": "10 Marina Boulevard, Tower 2",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"%s
            }
            """.formatted(names, email, phone, nricField);
        return mvc.post().uri("/api/v1/clients")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)
            .header("X-CRM-User-Initiated", "true")
            .with(agent("client-management/clients.write"))
            .exchange();
    }

    private MvcTestResult update(UUID clientId, long version, String address, String nric) {
        String nricField = nric == null ? "" : ",\n  \"nric\": \"" + nric + "\"";
        String body = """
            {
              "recordVersion": %d,
              "firstName": "Jane",
              "lastName": "Tan",
              "dateOfBirth": "1990-01-15",
              "gender": "Female",
              "email": "edit@example.com",
              "phoneNumber": "+6581110006",
              "address": "%s",
              "city": "Singapore",
              "state": "Singapore",
              "country": "Singapore",
              "postalCode": "018983"%s
            }
            """.formatted(version, address, nricField);
        return mvc.put().uri("/api/v1/clients/" + clientId)
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)
            .header("X-CRM-User-Initiated", "true")
            .with(agent("client-management/clients.write"))
            .exchange();
    }

    private static UUID clientId(MvcTestResult created) throws Exception {
        assertThat(created).hasStatus(HttpStatus.CREATED);
        String location = created.getResponse().getHeader("Location");
        return UUID.fromString(location.substring("/api/v1/clients/".length()));
    }

    private RequestPostProcessor agent(String scope) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
            new AccessTokenIdentity("agent-123", "jti-agent-123", Instant.parse("2026-09-18T06:00:00Z"),
                "test-frontend-client", Set.of(scope)),
            null,
            Set.of(new SimpleGrantedAuthority("SCOPE_" + scope))));
    }
}
