package com.scrooge.crm.clientmanagement.domain.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.FakeNricProtection;
import com.scrooge.crm.clientmanagement.domain.client.Nric;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ClientOnboardingServiceTest {

    private static final Instant NOW = Instant.parse("2026-10-27T10:00:00Z");
    private static final String LEGAL_ENTITY_ID = "SG-LEGAL-1";
    private static final String CLIENT_NRIC = "S1234567D";
    private static final UUID AGENT_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final String S3_BUCKET = "scrooge-onboarding-docs";

    @Mock
    private ClientRepository clients;

    @Mock
    private ClientVerificationTokenRepository tokens;

    @Mock
    private ClientDocumentRepository documents;

    @Mock
    private OnboardingStoragePort storage;

    @Mock
    private OnboardingQueuePort queue;

    @Mock
    private NotificationOutboxPort notifications;

    @Mock
    private AuditOutboxPort audits;

    @Mock
    private PayloadEncryptionPort encryption;

    private final FakeNricProtection nricProtection = new FakeNricProtection();
    private Clock clock;
    private ZoneId zone;
    private ClientOnboardingService service;

    @BeforeEach
    void setUp() {
        clock = Clock.fixed(NOW, ZoneId.of("Asia/Singapore"));
        zone = ZoneId.of("Asia/Singapore");
        org.mockito.Mockito.lenient().when(encryption.encrypt(any(String.class))).thenAnswer(inv -> {
            String str = inv.getArgument(0, String.class);
            return new EncryptedPayload("k1", str.getBytes());
        });
        org.mockito.Mockito.lenient().when(clients.saveAndFlush(any(Client.class))).thenAnswer(inv -> inv.getArgument(0));

        service = new ClientOnboardingService(
            clients,
            tokens,
            documents,
            storage,
            queue,
            notifications,
            audits,
            encryption,
            clock,
            zone,
            S3_BUCKET,
            nricProtection
        );
    }

    private Client createSampleClient(UUID clientId) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Alice"),
            new PersonName("Tan"),
            LocalDate.of(1990, 5, 15),
            Gender.FEMALE,
            new EmailAddress("alice.tan@example.com"),
            new PhoneNumber("+6591234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        Client client = Client.create(new ClientId(clientId), LEGAL_ENTITY_ID, AGENT_ID.toString(), profile, NOW);
        client.recordNric(nricProtection.protect(Nric.of(CLIENT_NRIC), LEGAL_ENTITY_ID, clientId));
        return client;
    }

    private static OnboardingQueueMessage reading(String key, String extraction) {
        return reading(key, extraction, null, null);
    }

    private static OnboardingQueueMessage reading(String key, String extraction, String number, String numberStatus) {
        return new OnboardingQueueMessage("receipt", key, "READ", extraction, number, numberStatus);
    }

    private Actor createAgentActor() {
        return new Actor(
            "agent-cognito-sub",
            "refresh-family-1",
            NOW.minusSeconds(60),
            "frontend-client",
            Set.of("client-management/clients.write"),
            AGENT_ID,
            LEGAL_ENTITY_ID
        );
    }

    @Test
    @DisplayName("createAndSendMagicLink creates token, sets client status, dispatches email, and returns raw token")
    void createAndSendMagicLinkSuccess() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        Actor actor = createAgentActor();

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_ID.toString(), clientId, ClientLifecycle.DELETED))
            .thenReturn(Optional.of(client));

        String rawToken = service.createAndSendMagicLink(clientId, actor, "corr-link");

        assertThat(rawToken).isNotBlank();
        assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.PENDING_SUBMISSION);

        ArgumentCaptor<ClientVerificationToken> tokenCaptor = ArgumentCaptor.forClass(ClientVerificationToken.class);
        verify(tokens).saveAndFlush(tokenCaptor.capture());
        ClientVerificationToken savedToken = tokenCaptor.getValue();
        assertThat(savedToken.getClientId()).isEqualTo(clientId);
        assertThat(savedToken.getTokenHash()).isEqualTo(ClientVerificationToken.hashToken(rawToken));
        assertThat(savedToken.getExpiresAt()).isEqualTo(NOW.plus(48, ChronoUnit.HOURS));

        ArgumentCaptor<EmailEvent> emailCaptor = ArgumentCaptor.forClass(EmailEvent.class);
        verify(notifications).append(emailCaptor.capture());
        EmailEvent email = emailCaptor.getValue();
        assertThat(email.eventType()).isEqualTo(EmailEventType.ONBOARDING_MAGIC_LINK);
        assertThat(email.clientId()).isEqualTo(clientId);

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        AuditEvent audit = auditCaptor.getValue();
        assertThat(audit.action()).isEqualTo(AuditAction.VERIFICATION_LINK_SENT);
        assertThat(audit.outcome()).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(audit.clientId()).isEqualTo(clientId);
        assertThat(audit.actorId()).isEqualTo(AGENT_ID.toString());
        assertThat(audit.correlationId()).isEqualTo("corr-link");
        assertThat(audit.legalEntityId()).isEqualTo(LEGAL_ENTITY_ID);
        assertThat(audit.occurredAt()).isEqualTo(NOW);
        String payload = new String(audit.changeData().ciphertext());
        assertThat(payload).isEqualTo("{\"clientId\":\"" + clientId + "\"}");
        assertThat(payload).doesNotContain(rawToken, "alice.tan@example.com");
    }

    @Test
    @DisplayName("createAndSendMagicLink invalidates prior active tokens for the client")
    void createAndSendMagicLinkInvalidatesPriorActiveTokens() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        Actor actor = createAgentActor();

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_ID.toString(), clientId, ClientLifecycle.DELETED))
            .thenReturn(Optional.of(client));

        ClientVerificationToken priorToken1 = new ClientVerificationToken(
            UUID.randomUUID(), clientId, "hash1", NOW.plus(48, ChronoUnit.HOURS), NOW.minus(1, ChronoUnit.HOURS)
        );
        ClientVerificationToken priorToken2 = new ClientVerificationToken(
            UUID.randomUUID(), clientId, "hash2", NOW.plus(48, ChronoUnit.HOURS), NOW.minus(2, ChronoUnit.HOURS)
        );
        when(tokens.findByClientIdAndUsedAtIsNull(clientId))
            .thenReturn(List.of(priorToken1, priorToken2));

        service.createAndSendMagicLink(clientId, actor, "corr-link");

        assertThat(priorToken1.isUsable(NOW)).isFalse();
        assertThat(priorToken2.isUsable(NOW)).isFalse();
        verify(tokens).saveAllAndFlush(List.of(priorToken1, priorToken2));
    }

    @Test
    @DisplayName("createAndSendMagicLink marks prior non-rejected client documents as REJECTED")
    void createAndSendMagicLinkMarksPriorDocumentsRejected() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        Actor actor = createAgentActor();

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_ID.toString(), clientId, ClientLifecycle.DELETED))
            .thenReturn(Optional.of(client));

        ClientDocument priorDoc1 = new ClientDocument(
            UUID.randomUUID(), clientId, "ID_DOCUMENT", "id.pdf", "application/pdf",
            1024L, "s3/id", ClientDocumentStatus.READ, NOW.minus(1, ChronoUnit.HOURS)
        );
        ClientDocument priorDoc2 = new ClientDocument(
            UUID.randomUUID(), clientId, "PROOF_OF_ADDRESS", "addr.pdf", "application/pdf",
            1024L, "s3/addr", ClientDocumentStatus.FAILED, NOW.minus(1, ChronoUnit.HOURS)
        );
        ClientDocument alreadyRejectedDoc = new ClientDocument(
            UUID.randomUUID(), clientId, "ID_DOCUMENT", "old_id.pdf", "application/pdf",
            1024L, "s3/old_id", ClientDocumentStatus.REJECTED, NOW.minus(2, ChronoUnit.HOURS)
        );

        when(documents.findByClientIdOrderByUploadedAtDesc(clientId))
            .thenReturn(List.of(priorDoc1, priorDoc2, alreadyRejectedDoc));

        service.createAndSendMagicLink(clientId, actor, "corr-link");

        assertThat(priorDoc1.status()).isEqualTo("REJECTED");
        assertThat(priorDoc2.status()).isEqualTo("REJECTED");
        assertThat(alreadyRejectedDoc.status()).isEqualTo("REJECTED");
        verify(documents).saveAllAndFlush(List.of(priorDoc1, priorDoc2));
    }

    @Test
    @DisplayName("createAndSendMagicLink throws clientNotFound when client is missing or deleted")
    void createAndSendMagicLinkClientNotFound() {
        UUID clientId = UUID.randomUUID();
        Actor actor = createAgentActor();

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_ID.toString(), clientId, ClientLifecycle.DELETED))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.createAndSendMagicLink(clientId, actor, "corr-link"))
            .isInstanceOf(DomainException.class)
            .matches(ex -> ((DomainException) ex).kind() == DomainException.Kind.CLIENT_NOT_FOUND);
    }

    @Test
    @DisplayName("validateToken returns profile info for valid token")
    void validateTokenSuccess() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        String rawToken = "supersecretrawtokenthatislongenough12345";
        String hash = ClientVerificationToken.hashToken(rawToken);

        ClientVerificationToken token = new ClientVerificationToken(
            UUID.randomUUID(), clientId, hash, NOW.plus(48, ChronoUnit.HOURS), NOW
        );

        when(tokens.findByTokenHash(hash)).thenReturn(Optional.of(token));
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        OnboardingClientProfile profile = service.validateToken(rawToken);

        assertThat(profile.clientId()).isEqualTo(clientId);
        assertThat(profile.firstName()).isEqualTo("Alice");
        assertThat(profile.lastName()).isEqualTo("Tan");
        assertThat(profile.email()).isEqualTo("alice.tan@example.com");
    }

    @Test
    @DisplayName("validateToken throws exception when token is expired or used")
    void validateTokenExpiredOrUsed() {
        UUID clientId = UUID.randomUUID();
        String rawToken = "expiredtokentest";
        String hash = ClientVerificationToken.hashToken(rawToken);

        // Expired token
        ClientVerificationToken expiredToken = new ClientVerificationToken(
            UUID.randomUUID(), clientId, hash, NOW.minus(1, ChronoUnit.HOURS), NOW.minus(49, ChronoUnit.HOURS)
        );
        when(tokens.findByTokenHash(hash)).thenReturn(Optional.of(expiredToken));

        assertThatThrownBy(() -> service.validateToken(rawToken))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("expired or has already been used");

        // Used token
        ClientVerificationToken usedToken = new ClientVerificationToken(
            UUID.randomUUID(), clientId, hash, NOW.plus(24, ChronoUnit.HOURS), NOW.minus(1, ChronoUnit.HOURS), NOW
        );
        when(tokens.findByTokenHash(hash)).thenReturn(Optional.of(usedToken));

        assertThatThrownBy(() -> service.validateToken(rawToken))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("expired or has already been used");
    }

    @Test
    @DisplayName("submitDocuments validates mime types, stores in S3, requests read, and marks processing")
    void submitDocumentsSuccess() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        String rawToken = "validsubmissiontoken";
        String hash = ClientVerificationToken.hashToken(rawToken);

        ClientVerificationToken token = new ClientVerificationToken(
            UUID.randomUUID(), clientId, hash, NOW.plus(48, ChronoUnit.HOURS), NOW
        );

        when(tokens.findByTokenHash(hash)).thenReturn(Optional.of(token));
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        byte[] idBytes = new byte[4_500_000]; // Exact decimal PDF limit
        byte[] addrBytes = new byte[3_750_000]; // Exact decimal image limit

        service.submitDocuments(
            rawToken,
            "passport.pdf",
            "application/pdf",
            idBytes,
            "bill.jpg",
            "image/jpeg",
            addrBytes
        );

        verify(storage).store(org.mockito.ArgumentMatchers.startsWith("onboarding/" + clientId + "/"), eq(idBytes), eq("application/pdf"));
        verify(storage).store(org.mockito.ArgumentMatchers.startsWith("onboarding/" + clientId + "/"), eq(addrBytes), eq("image/jpeg"));

        ArgumentCaptor<ClientDocument> docCaptor = ArgumentCaptor.forClass(ClientDocument.class);
        verify(documents, org.mockito.Mockito.times(2)).saveAndFlush(docCaptor.capture());
        List<ClientDocument> savedDocs = docCaptor.getAllValues();
        assertThat(savedDocs).hasSize(2);

        verify(queue, org.mockito.Mockito.times(2)).requestRead(eq(S3_BUCKET), any());

        assertThat(token.isUsable(NOW)).isFalse();
        assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.PROCESSING);
    }

    @Test
    @DisplayName("submitDocuments rejects unsupported mime types or excessive file sizes")
    void submitDocumentsValidationFailures() {
        UUID clientId = UUID.randomUUID();
        String rawToken = "tokentestval";
        String hash = ClientVerificationToken.hashToken(rawToken);

        ClientVerificationToken token = new ClientVerificationToken(
            UUID.randomUUID(), clientId, hash, NOW.plus(48, ChronoUnit.HOURS), NOW
        );
        when(tokens.findByTokenHash(hash)).thenReturn(Optional.of(token));

        // Unsupported mime type
        assertThatThrownBy(() -> service.submitDocuments(
            rawToken, "doc.exe", "application/x-msdownload", new byte[100], "bill.jpg", "image/jpeg", new byte[100]
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("unsupported MIME type");

        // PDF exceeds 4.5MB
        int overPdfLimit = 4_500_001;
        assertThatThrownBy(() -> service.submitDocuments(
            rawToken, "doc.pdf", "application/pdf", new byte[overPdfLimit], "bill.jpg", "image/jpeg", new byte[100]
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exceeds maximum allowed size of 4.5MB");

        // Image exceeds 3.75MB
        int overImgLimit = 3_750_001;
        assertThatThrownBy(() -> service.submitDocuments(
            rawToken, "doc.pdf", "application/pdf", new byte[100], "bill.jpg", "image/jpeg", new byte[overImgLimit]
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exceeds maximum allowed size of 3.75MB");
    }

    @Test
    void rejectsOversizedFirstImageBeforeSideEffects() {
        UUID clientId = UUID.randomUUID();
        String rawToken = "synthetic-boundary-token";
        var token = new ClientVerificationToken(UUID.randomUUID(), clientId,
            ClientVerificationToken.hashToken(rawToken), NOW.plus(48, ChronoUnit.HOURS), NOW);
        when(tokens.findByTokenHash(ClientVerificationToken.hashToken(rawToken))).thenReturn(Optional.of(token));
        assertThatThrownBy(() -> service.submitDocuments(rawToken, "id.jpg", "image/jpeg", new byte[3_750_001],
            "address.pdf", "application/pdf", new byte[100])).isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(storage, queue, documents);
        assertThat(token.isUsable(NOW)).isTrue();
    }

    @Test
    void rejectsOversizedSecondPdfBeforeSideEffects() {
        UUID clientId = UUID.randomUUID();
        String rawToken = "synthetic-pdf-token";
        var token = new ClientVerificationToken(UUID.randomUUID(), clientId,
            ClientVerificationToken.hashToken(rawToken), NOW.plus(48, ChronoUnit.HOURS), NOW);
        when(tokens.findByTokenHash(ClientVerificationToken.hashToken(rawToken))).thenReturn(Optional.of(token));
        assertThatThrownBy(() -> service.submitDocuments(rawToken, "id.jpg", "image/jpeg", new byte[100],
            "address.pdf", "application/pdf", new byte[4_500_001])).isInstanceOf(IllegalArgumentException.class);
        org.mockito.Mockito.verifyNoInteractions(storage, queue, documents);
        assertThat(token.isUsable(NOW)).isTrue();
    }

    @Test
    @DisplayName("applyReading does not transition client if second document is still PENDING")
    void applyReadingFirstDocStillPending() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        client.markProcessing(NOW);

        String idKey = "onboarding/" + clientId + "/id-key";
        String addrKey = "onboarding/" + clientId + "/addr-key";

        ClientDocument idDoc = new ClientDocument(
            UUID.randomUUID(), clientId, "ID_DOCUMENT", "passport.pdf", "application/pdf", 1000, idKey, "PENDING", NOW
        );
        ClientDocument addrDoc = new ClientDocument(
            UUID.randomUUID(), clientId, "PROOF_OF_ADDRESS", "bill.jpg", "image/jpeg", 2000, addrKey, "PENDING", NOW
        );

        when(documents.findByStoredS3Key(idKey)).thenReturn(Optional.of(idDoc));
        when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(idDoc, addrDoc));

        service.applyReading(reading(idKey, "{\"kind\":\"PASSPORT\",\"names\":[\"ALICE TAN\"]}"));

        assertThat(idDoc.status()).isEqualTo("READ");
        verify(audits, never()).append(any());
        assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.PROCESSING);
    }

    @Test
    @DisplayName("applyReading auto-approves client when all deterministic checks pass")
    void applyReadingAutoApproveSuccess() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        client.markProcessing(NOW);

        String idKey = "onboarding/" + clientId + "/id-key";
        String addrKey = "onboarding/" + clientId + "/addr-key";

        String idExtraction = """
            {
              "kind": "ID_CARD",
              "names": ["ALICE TAN"],
              "dateOfBirth": "1990-05-15",
              "expiryDate": "2030-01-01"
            }
            """;

        String addrExtraction = """
            {
              "kind": "UTILITY_BILL",
              "names": ["ALICE TAN"],
              "address": "10 Marina Boulevard, Singapore 018983",
              "issueDate": "2026-09-01"
            }
            """;

        ClientDocument idDoc = new ClientDocument(
            UUID.randomUUID(), clientId, "ID_DOCUMENT", "nric.pdf", "application/pdf", 1000, idKey, "READ", idExtraction, null, NOW
        );
        idDoc.recordIdentityNumber(IdentityNumberStatus.READ, nricProtection.hashOf(CLIENT_NRIC, LEGAL_ENTITY_ID), "567D");
        ClientDocument addrDoc = new ClientDocument(
            UUID.randomUUID(), clientId, "PROOF_OF_ADDRESS", "bill.jpg", "image/jpeg", 2000, addrKey, "PENDING", null, null, NOW
        );

        when(documents.findByStoredS3Key(addrKey)).thenReturn(Optional.of(addrDoc));
        when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(addrDoc, idDoc));
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        service.applyReading(reading(addrKey, addrExtraction));

        assertThat(addrDoc.status()).isEqualTo("READ");
        assertThat(addrDoc.checkResultsJson()).contains("autoApproved");
        assertThat(idDoc.checkResultsJson()).contains("autoApproved");

        assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.APPROVED);
        assertThat(client.lifecycle()).isEqualTo(ClientLifecycle.ACTIVE);
        assertThat(client.verifiedBy()).isEqualTo("system:auto-verifier");

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        AuditEvent event = auditCaptor.getValue();
        assertThat(event.action()).isEqualTo(AuditAction.VERIFY);
        assertThat(event.outcome()).isEqualTo(AuditOutcome.SUCCESS);
    }

    @Test
    @DisplayName("applyReading marks manual review required when checks fail")
    void applyReadingRequiresManualReview() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        client.markProcessing(NOW);

        String idKey = "onboarding/" + clientId + "/id-key";
        String addrKey = "onboarding/" + clientId + "/addr-key";

        // Expired passport -> check will fail
        String idExtraction = """
            {
              "kind": "PASSPORT",
              "names": ["ALICE TAN"],
              "dateOfBirth": "1990-05-15",
              "expiryDate": "2020-01-01"
            }
            """;

        String addrExtraction = """
            {
              "kind": "UTILITY_BILL",
              "names": ["ALICE TAN"],
              "address": "10 Marina Boulevard, Singapore 018983",
              "issueDate": "2026-09-01"
            }
            """;

        ClientDocument idDoc = new ClientDocument(
            UUID.randomUUID(), clientId, "ID_DOCUMENT", "passport.pdf", "application/pdf", 1000, idKey, "READ", idExtraction, null, NOW
        );
        ClientDocument addrDoc = new ClientDocument(
            UUID.randomUUID(), clientId, "PROOF_OF_ADDRESS", "bill.jpg", "image/jpeg", 2000, addrKey, "PENDING", null, null, NOW
        );

        when(documents.findByStoredS3Key(addrKey)).thenReturn(Optional.of(addrDoc));
        when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(addrDoc, idDoc));
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        service.applyReading(reading(addrKey, addrExtraction));

        assertThat(addrDoc.status()).isEqualTo("READ");
        assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.MANUAL_REVIEW_REQUIRED);

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        AuditEvent event = auditCaptor.getValue();
        assertThat(event.action()).isEqualTo(AuditAction.VERIFY);
        assertThat(event.outcome()).isEqualTo(AuditOutcome.FAILED);
    }

    @Test
    @DisplayName("getClientDocuments returns list of documents for authorized agent")
    void getClientDocumentsAuthorized() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        Actor actor = createAgentActor();

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_ID.toString(), clientId, ClientLifecycle.DELETED))
            .thenReturn(Optional.of(client));

        ClientDocument doc = new ClientDocument(
            UUID.randomUUID(), clientId, "ID_DOCUMENT", "passport.pdf", "application/pdf", 1000, "key1", "READ", NOW
        );
        when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(doc));

        List<ClientDocument> result = service.getClientDocuments(clientId, actor);
        assertThat(result).hasSize(1);
        assertThat(result.getFirst().documentType()).isEqualTo("ID_DOCUMENT");
    }

    @Test
    @DisplayName("an identity document's NRIC/FIN is kept as a hash and last 4, and a match auto-approves")
    void identityNumberIsHashedAndMatched() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        client.markProcessing(NOW);
        ClientDocument idDoc = idCardPending(clientId);
        ClientDocument addrDoc = addressRead(clientId);
        when(documents.findByStoredS3Key(idDoc.storedS3Key())).thenReturn(Optional.of(idDoc));
        when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(addrDoc, idDoc));
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        service.applyReading(reading(idDoc.storedS3Key(), ID_CARD_READING, " s1234567d ", "READ"));

        assertThat(idDoc.identityNumberStatus()).isEqualTo(IdentityNumberStatus.READ);
        assertThat(idDoc.identityNumberHmac()).isEqualTo(client.nricHmac());
        assertThat(idDoc.identityNumberLast4()).isEqualTo("567D");
        assertThat(idDoc.extractionJson()).doesNotContain("1234567");
        assertThat(idDoc.checkResultsJson()).contains("*****567D matches the client's record").doesNotContain("1234567");
        assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.APPROVED);
    }

    @Test
    @DisplayName("a different NRIC/FIN on the identity document fails its check and goes to manual review")
    void differentIdentityNumberFails() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId);
        client.markProcessing(NOW);
        ClientDocument idDoc = idCardPending(clientId);
        ClientDocument addrDoc = addressRead(clientId);
        when(documents.findByStoredS3Key(idDoc.storedS3Key())).thenReturn(Optional.of(idDoc));
        when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(addrDoc, idDoc));
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        service.applyReading(reading(idDoc.storedS3Key(), ID_CARD_READING, "T1234567J", "READ"));

        assertThat(idDoc.identityNumberLast4()).isEqualTo("567J");
        assertThat(idDoc.checkResultsJson())
            .contains("The document shows *****567J, the client's record *****567D")
            .doesNotContain("T1234567J");
        assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.MANUAL_REVIEW_REQUIRED);
    }

    @Test
    @DisplayName("no number, a wrong check letter, or a client with no NRIC/FIN is UNKNOWN and goes to manual review")
    void missingOrInvalidIdentityNumberIsUnknown() {
        record Case(String number, String status, boolean clientHasNric, IdentityNumberStatus stored) { }
        for (Case c : List.of(
            new Case(null, "NOT_FOUND", true, IdentityNumberStatus.NOT_FOUND),
            new Case(null, null, true, IdentityNumberStatus.NOT_FOUND),
            new Case(null, "INVALID_CHECKSUM", true, IdentityNumberStatus.INVALID_CHECKSUM),
            new Case("S1234567A", "READ", true, IdentityNumberStatus.INVALID_CHECKSUM),
            new Case(CLIENT_NRIC, "READ", false, IdentityNumberStatus.READ))) {
            UUID clientId = UUID.randomUUID();
            Client client = c.clientHasNric() ? createSampleClient(clientId) : clientWithoutNric(clientId);
            client.markProcessing(NOW);
            ClientDocument idDoc = idCardPending(clientId);
            ClientDocument addrDoc = addressRead(clientId);
            when(documents.findByStoredS3Key(idDoc.storedS3Key())).thenReturn(Optional.of(idDoc));
            when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(addrDoc, idDoc));
            when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

            service.applyReading(reading(idDoc.storedS3Key(), ID_CARD_READING, c.number(), c.status()));

            assertThat(idDoc.identityNumberStatus()).isEqualTo(c.stored());
            assertThat(idDoc.checkResultsJson())
                .contains("\"rule\":\"nric\",\"label\":\"NRIC/FIN Match\",\"outcome\":\"UNKNOWN\"");
            assertThat(client.verificationStatus()).isEqualTo(VerificationStatus.MANUAL_REVIEW_REQUIRED);
        }
    }

    @Test
    @DisplayName("a proof-of-address document never keeps an identity number")
    void addressDocumentKeepsNoIdentityNumber() {
        UUID clientId = UUID.randomUUID();
        ClientDocument addrDoc = new ClientDocument(UUID.randomUUID(), clientId, "PROOF_OF_ADDRESS", "bill.pdf",
            "application/pdf", 2000, "onboarding/" + clientId + "/addr", "PENDING", NOW);
        when(documents.findByStoredS3Key(addrDoc.storedS3Key())).thenReturn(Optional.of(addrDoc));
        when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(addrDoc));

        service.applyReading(reading(addrDoc.storedS3Key(), ADDRESS_READING, CLIENT_NRIC, "READ"));

        assertThat(addrDoc.identityNumberStatus()).isNull();
        assertThat(addrDoc.identityNumberHmac()).isNull();
    }

    private static final String ID_CARD_READING = """
        {"kind": "ID_CARD", "names": ["ALICE TAN"], "dateOfBirth": "1990-05-15"}""";
    private static final String ADDRESS_READING = """
        {"kind": "UTILITY_BILL", "names": ["ALICE TAN"], "address": "10 Marina Boulevard, Singapore 018983",
         "issueDate": "2026-09-01"}""";

    private Client clientWithoutNric(UUID clientId) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Alice"),
            new PersonName("Tan"),
            LocalDate.of(1990, 5, 15),
            Gender.FEMALE,
            new EmailAddress("alice.tan@example.com"),
            new PhoneNumber("+6591234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        return Client.create(new ClientId(clientId), LEGAL_ENTITY_ID, AGENT_ID.toString(), profile, NOW);
    }

    private static ClientDocument idCardPending(UUID clientId) {
        return new ClientDocument(UUID.randomUUID(), clientId, "ID_DOCUMENT", "nric.png", "image/png", 1000,
            "onboarding/" + clientId + "/id", "PENDING", NOW);
    }

    private static ClientDocument addressRead(UUID clientId) {
        return new ClientDocument(UUID.randomUUID(), clientId, "PROOF_OF_ADDRESS", "bill.pdf", "application/pdf", 2000,
            "onboarding/" + clientId + "/addr", "READ", ADDRESS_READING, null, NOW);
    }
}
