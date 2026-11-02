package com.scrooge.crm.clientmanagement.domain.onboarding;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.Nric;
import com.scrooge.crm.clientmanagement.domain.client.NricProtectionPort;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.EmailFingerprint;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
public class ClientOnboardingService {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ClientOnboardingService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final ClientRepository clients;
    private final ClientVerificationTokenRepository tokens;
    private final ClientDocumentRepository documents;
    private final OnboardingStoragePort storage;
    private final OnboardingQueuePort queue;
    private final NotificationOutboxPort notifications;
    private final AuditOutboxPort audits;
    private final PayloadEncryptionPort encryption;
    private final Clock clock;
    private final ZoneId calendarZone;
    private final String bucketName;
    private final OnboardingNotificationPort directNotifications;
    private final NricProtectionPort nricProtection;

    @Autowired
    public ClientOnboardingService(
        ClientRepository clients,
        ClientVerificationTokenRepository tokens,
        ClientDocumentRepository documents,
        OnboardingStoragePort storage,
        OnboardingQueuePort queue,
        NotificationOutboxPort notifications,
        AuditOutboxPort audits,
        PayloadEncryptionPort encryption,
        Clock clock,
        ZoneId calendarZone,
        @Value("${crm.onboarding.bucket:${CRM_DOCUMENTS_BUCKET:scrooge-onboarding-docs}}") String bucketName,
        @Autowired(required = false) OnboardingNotificationPort directNotifications,
        NricProtectionPort nricProtection
    ) {
        this.clients = clients;
        this.tokens = tokens;
        this.documents = documents;
        this.storage = storage;
        this.queue = queue;
        this.notifications = notifications;
        this.audits = audits;
        this.encryption = encryption;
        this.clock = clock;
        this.calendarZone = calendarZone;
        this.bucketName = bucketName;
        this.directNotifications = directNotifications;
        this.nricProtection = nricProtection;
    }

    public ClientOnboardingService(
        ClientRepository clients,
        ClientVerificationTokenRepository tokens,
        ClientDocumentRepository documents,
        OnboardingStoragePort storage,
        OnboardingQueuePort queue,
        NotificationOutboxPort notifications,
        AuditOutboxPort audits,
        PayloadEncryptionPort encryption,
        Clock clock,
        ZoneId calendarZone,
        String bucketName,
        NricProtectionPort nricProtection
    ) {
        this(clients, tokens, documents, storage, queue, notifications, audits, encryption, clock, calendarZone, bucketName, null,
            nricProtection);
    }

    public ClientOnboardingService(
        ClientRepository clients,
        ClientVerificationTokenRepository tokens,
        ClientDocumentRepository documents,
        OnboardingStoragePort storage,
        OnboardingQueuePort queue,
        NotificationOutboxPort notifications,
        AuditOutboxPort audits,
        PayloadEncryptionPort encryption,
        Clock clock,
        NricProtectionPort nricProtection
    ) {
        this(clients, tokens, documents, storage, queue, notifications, audits, encryption, clock, ZoneId.of("Asia/Singapore"),
            "scrooge-onboarding-docs", null, nricProtection);
    }

    @Transactional
    public String createAndSendMagicLink(UUID clientId, Actor actor, String correlationId) {
        if (clientId == null) {
            throw new IllegalArgumentException("Client ID is required");
        }
        if (actor == null) {
            throw new IllegalArgumentException("Actor is required");
        }
        Client client = (actor.isAdministrator()
            ? clients.findByLegalEntityIdAndClientIdAndLifecycleNot(actor.legalEntityId(), clientId, ClientLifecycle.DELETED)
            : clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(actor.legalEntityId(), actor.userId().toString(), clientId, ClientLifecycle.DELETED))
            .orElseThrow(DomainException::clientNotFound);

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant expiresAt = now.plus(48, ChronoUnit.HOURS);

        List<ClientVerificationToken> priorTokens = tokens.findByClientIdAndUsedAtIsNull(clientId);
        for (ClientVerificationToken prior : priorTokens) {
            prior.markUsed(now);
        }
        if (!priorTokens.isEmpty()) {
            tokens.saveAllAndFlush(priorTokens);
        }

        List<ClientDocument> priorDocs = documents.findByClientIdOrderByUploadedAtDesc(clientId);
        List<ClientDocument> docsToReject = new ArrayList<>();
        for (ClientDocument doc : priorDocs) {
            if (!"REJECTED".equalsIgnoreCase(doc.status())) {
                doc.markRejected();
                docsToReject.add(doc);
            }
        }
        if (!docsToReject.isEmpty()) {
            documents.saveAllAndFlush(docsToReject);
        }

        String rawToken = UUID.randomUUID().toString().replace("-", "") + UUID.randomUUID().toString().replace("-", "");
        String tokenHash = ClientVerificationToken.hashToken(rawToken);

        ClientVerificationToken verificationToken = new ClientVerificationToken(
            UUID.randomUUID(),
            clientId,
            tokenHash,
            expiresAt,
            now
        );
        tokens.saveAndFlush(verificationToken);

        client.markPendingSubmission(now);
        clients.saveAndFlush(client);

        EmailRecipient recipient = new EmailRecipient(
            UUID.randomUUID(),
            EmailFingerprint.sha256Hex(client.emailNormalized()),
            encryption.encrypt(client.emailNormalized())
        );

        notifications.append(new EmailEvent(
            UUID.randomUUID(),
            "email:onboarding-magic-link:" + clientId + ":" + tokenHash.substring(0, 16),
            "onboarding-" + clientId,
            client.legalEntityId(),
            actor.userId().toString(),
            clientId,
            EmailEventType.ONBOARDING_MAGIC_LINK,
            now,
            List.of(recipient)
        ));

        // Who sent the client a link, and when. The payload names the client only: never the token or the address.
        audits.append(new AuditEvent(
            UUID.randomUUID(),
            "audit:verification-link:" + clientId + ":" + tokenHash.substring(0, 16),
            correlationId == null || correlationId.isBlank() ? "onboarding-" + clientId : correlationId,
            client.legalEntityId(),
            actor.userId().toString(),
            clientId,
            AuditAction.VERIFICATION_LINK_SENT,
            AuditOutcome.SUCCESS,
            now,
            encryption.encrypt("{\"clientId\":\"" + clientId + "\"}")
        ));

        if (directNotifications != null) {
            directNotifications.sendDirectMagicLinkEmail(client.emailNormalized(), client.firstName(), client.lastName(), rawToken);
        }

        return rawToken;
    }

    public OnboardingClientProfile validateToken(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new IllegalArgumentException("Verification token is required");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String tokenHash = ClientVerificationToken.hashToken(rawToken);
        ClientVerificationToken token = tokens.findByTokenHash(tokenHash)
            .orElseThrow(() -> new IllegalArgumentException("Invalid verification token"));

        if (!token.isUsable(now)) {
            throw new IllegalArgumentException("Verification token is expired or has already been used");
        }

        Client client = clients.findByClientId(token.clientId())
            .orElseThrow(DomainException::clientNotFound);

        return new OnboardingClientProfile(
            client.clientId().value(),
            client.firstName(),
            client.lastName(),
            client.emailNormalized()
        );
    }

    @Transactional
    public void submitDocuments(
        String rawToken,
        String idFilename,
        String idMime,
        byte[] idBytes,
        String addrFilename,
        String addrMime,
        byte[] addrBytes
    ) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new IllegalArgumentException("Verification token is required");
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String tokenHash = ClientVerificationToken.hashToken(rawToken);
        ClientVerificationToken token = tokens.findByTokenHash(tokenHash)
            .orElseThrow(() -> new IllegalArgumentException("Invalid verification token"));

        if (!token.isUsable(now)) {
            throw new IllegalArgumentException("Verification token is expired or has already been used");
        }

        validateDocumentFile("ID document", idMime, idBytes);
        validateDocumentFile("Proof of address document", addrMime, addrBytes);

        Client client = clients.findByClientId(token.clientId())
            .orElseThrow(DomainException::clientNotFound);

        UUID clientId = client.clientId().value();
        String idKey = "onboarding/" + clientId + "/" + UUID.randomUUID() + "-id";
        String addrKey = "onboarding/" + clientId + "/" + UUID.randomUUID() + "-addr";

        storage.store(idKey, idBytes, idMime);
        storage.store(addrKey, addrBytes, addrMime);

        ClientDocument idDoc = new ClientDocument(
            UUID.randomUUID(),
            clientId,
            "ID_DOCUMENT",
            idFilename,
            idMime,
            idBytes.length,
            idKey,
            "PENDING",
            now
        );
        ClientDocument addrDoc = new ClientDocument(
            UUID.randomUUID(),
            clientId,
            "PROOF_OF_ADDRESS",
            addrFilename,
            addrMime,
            addrBytes.length,
            addrKey,
            "PENDING",
            now
        );
        documents.saveAndFlush(idDoc);
        documents.saveAndFlush(addrDoc);

        queue.requestRead(bucketName, idKey);
        queue.requestRead(bucketName, addrKey);

        token.markUsed(now);
        tokens.saveAndFlush(token);

        client.markProcessing(now);
        clients.saveAndFlush(client);
    }

    /**
     * Applies one reading. The NRIC/FIN the reader found on an identity document is hashed here, with
     * the client's legal entity, and only its hash and last 4 are kept; the number itself goes no further.
     */
    @Transactional
    public void applyReading(OnboardingQueueMessage reading) {
        String s3Key = reading.s3Key();
        if (s3Key == null || s3Key.isBlank()) {
            return;
        }
        Optional<ClientDocument> optDoc = documents.findByStoredS3Key(s3Key);
        if (optDoc.isEmpty()) {
            return;
        }
        ClientDocument doc = optDoc.get();
        doc.updateStatus(reading.status() != null ? reading.status() : "FAILED");
        if (reading.extractionJson() != null) {
            doc.updateExtractionJson(reading.extractionJson());
        }
        if ("ID_DOCUMENT".equalsIgnoreCase(doc.documentType())) {
            clients.findByClientId(doc.clientId()).ifPresent(owner ->
                recordIdentityNumber(doc, owner.legalEntityId(), reading.identityNumber(), reading.identityNumberStatus()));
        }
        documents.saveAndFlush(doc);

        UUID clientId = doc.clientId();
        List<ClientDocument> clientDocs = documents.findByClientIdOrderByUploadedAtDesc(clientId);

        ClientDocument idDoc = clientDocs.stream()
            .filter(d -> "ID_DOCUMENT".equalsIgnoreCase(d.documentType()) && !"REJECTED".equalsIgnoreCase(d.status()))
            .findFirst()
            .orElse(null);
        ClientDocument addrDoc = clientDocs.stream()
            .filter(d -> "PROOF_OF_ADDRESS".equalsIgnoreCase(d.documentType()) && !"REJECTED".equalsIgnoreCase(d.status()))
            .findFirst()
            .orElse(null);

        if (idDoc == null || addrDoc == null) {
            return;
        }
        if ("PENDING".equalsIgnoreCase(idDoc.status()) || "PENDING".equalsIgnoreCase(addrDoc.status())) {
            return;
        }

        Client client = clients.findByClientId(clientId).orElse(null);
        if (client == null || client.lifecycle() == ClientLifecycle.DELETED) {
            return;
        }

        LocalDate today = LocalDate.now(clock.withZone(calendarZone));
        OnboardingDocumentExtraction idExtraction = idDoc.extractionJson() != null
            ? OnboardingDocumentExtraction.fromJson(idDoc.extractionJson())
            : null;
        OnboardingDocumentExtraction addrExtraction = addrDoc.extractionJson() != null
            ? OnboardingDocumentExtraction.fromJson(addrDoc.extractionJson())
            : null;

        String clientFullName = client.firstName() + " " + client.lastName();
        NricEvidence nric = new NricEvidence(
            client.nricHmac(),
            client.nricLast4(),
            idDoc.identityNumberStatus(),
            idDoc.identityNumberHmac(),
            idDoc.identityNumberLast4()
        );
        OnboardingChecks.VerificationEvaluation evaluation = OnboardingChecks.evaluate(
            idExtraction,
            addrExtraction,
            clientFullName,
            client.dateOfBirth(),
            client.address(),
            client.postalCode(),
            today,
            nric
        );

        try {
            String idChecksJson = OBJECT_MAPPER.writeValueAsString(Map.of(
                "autoApproved", evaluation.autoApproved(),
                "summary", evaluation.summary(),
                "checks", evaluation.idChecks()
            ));
            idDoc.updateCheckResultsJson(idChecksJson);
            documents.saveAndFlush(idDoc);

            String addrChecksJson = OBJECT_MAPPER.writeValueAsString(Map.of(
                "autoApproved", evaluation.autoApproved(),
                "summary", evaluation.summary(),
                "checks", evaluation.addressChecks()
            ));
            addrDoc.updateCheckResultsJson(addrChecksJson);
            documents.saveAndFlush(addrDoc);
        } catch (Exception e) {
            idDoc.updateCheckResultsJson("{\"autoApproved\":" + evaluation.autoApproved() + "}");
            documents.saveAndFlush(idDoc);
            addrDoc.updateCheckResultsJson("{\"autoApproved\":" + evaluation.autoApproved() + "}");
            documents.saveAndFlush(addrDoc);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        if (evaluation.autoApproved()) {
            client.verify("system:auto-verifier", now);
            clients.saveAndFlush(client);
            appendAuditEvent(client, "system:auto-verifier", AuditOutcome.SUCCESS, evaluation.summary(), now);
        } else {
            client.markManualReviewRequired(now);
            clients.saveAndFlush(client);
            appendAuditEvent(client, "system:auto-verifier", AuditOutcome.FAILED, evaluation.summary(), now);
        }
    }

    /**
     * Keeps what the reader found as a hash and last 4. A number that arrives as READ but is not a valid
     * NRIC/FIN counts as a wrong check letter; a missing or unknown status (an older reader) as none found.
     */
    private void recordIdentityNumber(ClientDocument doc, String legalEntityId, String number, String readerStatus) {
        IdentityNumberStatus status = IdentityNumberStatus.fromReader(readerStatus);
        if (status != IdentityNumberStatus.READ) {
            doc.recordIdentityNumber(status, null, null);
        } else if (!Nric.isValid(number)) {
            doc.recordIdentityNumber(IdentityNumberStatus.INVALID_CHECKSUM, null, null);
        } else {
            Nric read = Nric.of(number);
            doc.recordIdentityNumber(IdentityNumberStatus.READ, nricProtection.indexHash(read, legalEntityId), read.last4());
        }
    }

    public List<ClientDocument> getClientDocuments(UUID clientId, Actor actor) {
        if (clientId == null) {
            throw new IllegalArgumentException("Client ID is required");
        }
        if (actor == null) {
            throw new IllegalArgumentException("Actor is required");
        }
        (actor.isAdministrator()
            ? clients.findByLegalEntityIdAndClientIdAndLifecycleNot(actor.legalEntityId(), clientId, ClientLifecycle.DELETED)
            : clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(actor.legalEntityId(), actor.userId().toString(), clientId, ClientLifecycle.DELETED))
            .orElseThrow(DomainException::clientNotFound);

        return documents.findByClientIdOrderByUploadedAtDesc(clientId);
    }

    public String generatePresignedDownloadUrl(String storedS3Key, Duration ttl) {
        return storage.presignedGetUrl(storedS3Key, ttl);
    }

    private void validateDocumentFile(String label, String mimeType, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException(label + " content must not be empty");
        }
        if (mimeType == null || mimeType.isBlank()) {
            throw new IllegalArgumentException(label + " MIME type is required");
        }
        String normalized = mimeType.strip().toLowerCase(Locale.ROOT);
        long size = bytes.length;
        long maxPdfBytes = (long) (4.5 * 1024 * 1024);
        long maxImageBytes = (long) (3.75 * 1024 * 1024);

        if (normalized.equals("application/pdf")) {
            if (size > maxPdfBytes) {
                throw new IllegalArgumentException(label + " PDF size exceeds maximum allowed size of 4.5MB");
            }
        } else if (normalized.equals("image/png")
            || normalized.equals("image/jpeg")
            || normalized.equals("image/jpg")
            || normalized.equals("image/webp")
            || normalized.equals("image/gif")) {
            if (size > maxImageBytes) {
                throw new IllegalArgumentException(label + " image size exceeds maximum allowed size of 3.75MB");
            }
        } else {
            throw new IllegalArgumentException(label + " has unsupported MIME type: " + mimeType);
        }
    }

    private void appendAuditEvent(Client client, String actorId, AuditOutcome outcome, String summary, Instant now) {
        String escapedSummary = summary != null ? summary.replace("\"", "\\\"") : "";
        String payload = "{\"clientId\":\"" + client.clientId().value()
            + "\",\"verifiedBy\":\"" + actorId + "\""
            + ",\"verificationStatus\":\"" + client.verificationStatus() + "\""
            + ",\"summary\":\"" + escapedSummary + "\"}";
        audits.append(new AuditEvent(
            UUID.randomUUID(),
            "audit:onboarding-verify:" + client.clientId().value() + ":" + now.toEpochMilli(),
            "onboarding-" + client.clientId().value(),
            client.legalEntityId(),
            actorId,
            client.clientId().value(),
            AuditAction.VERIFY,
            outcome,
            now,
            encryption.encrypt(payload)
        ));
    }
}
