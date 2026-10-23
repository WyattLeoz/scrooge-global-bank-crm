package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.EmailFingerprint;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owns manual attestation, version-bound approval and durable side-effect intent. */
@Service
public class VerificationReviewService {
    public record Submission(VerificationReview review, boolean replayed) { }

    private final ClientRepository clients;
    private final VerificationReviewRepository reviews;
    private final VerificationEvidenceReferenceRepository references;
    private final ClientOperationAuthorizationService authorization;
    private final AuditOutboxPort audits;
    private final NotificationOutboxPort notifications;
    private final PayloadEncryptionPort encryption;
    private final Clock clock;

    public VerificationReviewService(ClientRepository clients, VerificationReviewRepository reviews,
                                    VerificationEvidenceReferenceRepository references,
                                    ClientOperationAuthorizationService authorization, AuditOutboxPort audits,
                                    NotificationOutboxPort notifications, PayloadEncryptionPort encryption, Clock clock) {
        this.clients = clients;
        this.reviews = reviews;
        this.references = references;
        this.authorization = authorization;
        this.audits = audits;
        this.notifications = notifications;
        this.encryption = encryption;
        this.clock = clock;
    }

    @Transactional
    public Submission submit(UUID clientId, UUID idempotencyKey, VerificationReviewCommand command,
                             Actor actor, String correlationId) {
        if (clientId == null || idempotencyKey == null || command == null || actor == null) {
            throw new IllegalArgumentException("Client, idempotency key, review and actor are required");
        }
        Actor reviewer = authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);
        Client client = clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            reviewer.legalEntityId(), reviewer.userId().toString(), clientId, ClientLifecycle.DELETED
        ).orElseThrow(DomainException::clientNotFound);

        var previous = reviews.findByLegalEntityIdAndReviewedByAndIdempotencyKey(
            reviewer.legalEntityId(), reviewer.userId().toString(), idempotencyKey);
        if (previous.isPresent()) {
            VerificationReview review = previous.orElseThrow();
            if (!review.clientId().equals(clientId) || !review.command().equals(command)) {
                throw DomainException.conflict("The idempotency key was reused with a different review");
            }
            return new Submission(review, true);
        }
        if (command.profileVersion() != client.recordVersion()) throw DomainException.staleVersion();
        if (client.verificationStatus() == VerificationStatus.APPROVED) {
            throw DomainException.conflict("Client is already approved; a new review requires a changed profile");
        }

        VerificationEvidenceReference reference = references
            .findByLegalEntityIdAndReviewMethodAndEvidenceReference(
                reviewer.legalEntityId(), command.reviewMethod(), command.evidenceReference())
            .orElseGet(() -> references.saveAndFlush(
                new VerificationEvidenceReference(reviewer.legalEntityId(), clientId, command)));
        if (!reference.clientId().equals(clientId) || reference.profileVersion() != command.profileVersion()) {
            throw DomainException.conflict("Evidence reference is already bound to another client or profile version");
        }

        // PostgreSQL stores microseconds; the first receipt and an eventual replay must be identical.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        VerificationReview review = reviews.saveAndFlush(new VerificationReview(
            reference, command, reviewer.userId().toString(), now, idempotencyKey));
        if (review.approvedAtSubmission()) {
            client.verify(reviewer.userId().toString(), now);
            clients.saveAndFlush(client);
        }
        appendAudit(review, correlationId);
        if (review.approvedAtSubmission()) appendNotification(client, review, correlationId);
        return new Submission(review, false);
    }

    @Transactional(readOnly = true)
    public Page<VerificationReview> history(UUID clientId, Actor actor, Pageable pageable, String correlationId) {
        if (clientId == null || actor == null || pageable == null) {
            throw new IllegalArgumentException("Client, actor and pagination are required");
        }
        Actor reviewer = authorization.reauthorizeRead(actor, actor.legalEntityId(), correlationId);
        (reviewer.isAdministrator()
            ? clients.findByLegalEntityIdAndClientIdAndLifecycleNot(reviewer.legalEntityId(), clientId, ClientLifecycle.DELETED)
            : clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
                reviewer.legalEntityId(), reviewer.userId().toString(), clientId, ClientLifecycle.DELETED))
            .orElseThrow(DomainException::clientNotFound);
        return reviews.findByLegalEntityIdAndClientIdOrderByReviewedAtDescSequenceDesc(
            reviewer.legalEntityId(), clientId, pageable);
    }

    private void appendAudit(VerificationReview review, String correlationId) {
        String payload = "{\"reviewId\":\"" + review.reviewId() + "\",\"clientId\":\"" + review.clientId()
            + "\",\"profileVersion\":" + review.profileVersion()
            + ",\"reviewedBy\":\"" + review.reviewedBy() + "\",\"reviewedAt\":\"" + review.reviewedAt()
            + "\",\"reviewMethod\":\"" + review.reviewMethod() + "\",\"result\":\"" + review.result()
            + "\",\"reasonCode\":\"" + review.reasonCode() + "\",\"approvedAtSubmission\":"
            + review.approvedAtSubmission() + "}";
        audits.append(new AuditEvent(UUID.randomUUID(), "audit:verification-review:" + review.reviewId(),
            correlationId, review.legalEntityId(), review.reviewedBy(), review.clientId(), AuditAction.VERIFY,
            review.approvedAtSubmission() ? AuditOutcome.SUCCESS : AuditOutcome.FAILED,
            review.reviewedAt(), encryption.encrypt(payload)));
    }

    private void appendNotification(Client client, VerificationReview review, String correlationId) {
        EmailRecipient recipient = new EmailRecipient(UUID.randomUUID(), EmailFingerprint.sha256Hex(client.emailNormalized()),
            encryption.encrypt(client.emailNormalized()));
        notifications.append(new EmailEvent(UUID.randomUUID(), "email:verification-review:" + review.reviewId(),
            correlationId, review.legalEntityId(), review.reviewedBy(), review.clientId(),
            EmailEventType.VERIFICATION_CHANGED, review.reviewedAt(), List.of(recipient)));
    }
}
