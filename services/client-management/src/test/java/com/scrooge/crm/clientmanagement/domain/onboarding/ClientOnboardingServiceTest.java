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
            S3_BUCKET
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
        return Client.create(new ClientId(clientId), LEGAL_ENTITY_ID, AGENT_ID.toString(), profile, NOW);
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

        String rawToken = service.createAndSendMagicLink(clientId, actor);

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

        service.createAndSendMagicLink(clientId, actor);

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

        service.createAndSendMagicLink(clientId, actor);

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

        assertThatThrownBy(() -> service.createAndSendMagicLink(clientId, actor))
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

        byte[] idBytes = new byte[1024]; // 1KB PDF
        byte[] addrBytes = new byte[2048]; // 2KB JPEG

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
        int overPdfLimit = (int) (4.6 * 1024 * 1024);
        assertThatThrownBy(() -> service.submitDocuments(
            rawToken, "doc.pdf", "application/pdf", new byte[overPdfLimit], "bill.jpg", "image/jpeg", new byte[100]
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exceeds maximum allowed size of 4.5MB");

        // Image exceeds 3.75MB
        int overImgLimit = (int) (3.8 * 1024 * 1024);
        assertThatThrownBy(() -> service.submitDocuments(
            rawToken, "doc.pdf", "application/pdf", new byte[100], "bill.jpg", "image/jpeg", new byte[overImgLimit]
        )).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("exceeds maximum allowed size of 3.75MB");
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

        service.applyReading(idKey, "READ", "{\"kind\":\"PASSPORT\",\"names\":[\"ALICE TAN\"]}");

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
              "kind": "PASSPORT",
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
            UUID.randomUUID(), clientId, "ID_DOCUMENT", "passport.pdf", "application/pdf", 1000, idKey, "READ", idExtraction, null, NOW
        );
        ClientDocument addrDoc = new ClientDocument(
            UUID.randomUUID(), clientId, "PROOF_OF_ADDRESS", "bill.jpg", "image/jpeg", 2000, addrKey, "PENDING", null, null, NOW
        );

        when(documents.findByStoredS3Key(addrKey)).thenReturn(Optional.of(addrDoc));
        when(documents.findByClientIdOrderByUploadedAtDesc(clientId)).thenReturn(List.of(addrDoc, idDoc));
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        service.applyReading(addrKey, "READ", addrExtraction);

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

        service.applyReading(addrKey, "READ", addrExtraction);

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
}
