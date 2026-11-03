package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.account.ActiveAccountQuery;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingStoragePort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * GDPR erasure (Art. 17) of one client, by an Admin of the client's legal entity.
 *
 * <p>In one transaction: the client row becomes a soft-deleted tombstone with its personal data replaced;
 * notes, reminders, onboarding documents and links are deleted; the client's audit events and sent
 * emails keep their IDs but lose their encrypted values; a {@code CLIENT_ERASED} audit event with IDs
 * only and a {@code client.erased} business event are written to their outboxes. The other services act
 * on {@code client.erased} (the case service blanks its copies and files, Engagement & Outreach deletes
 * its notes) and the lake export leaves soft-deleted clients out.
 *
 * <p>The onboarding files are deleted from S3 before the transaction commits. If that fails nothing is
 * committed and the Admin can try again; if the commit fails after the files are gone, trying again
 * finishes the rest. Erasing an erased client changes nothing and returns the first erasure.
 *
 * <p>The audit trail keeps who did what to which client ID and when, under the Art. 17(3)(b) and (e)
 * exemption for records the bank must keep. Accounts and transactions are kept too, which is why a
 * client with an open account must have it closed first.
 */
@Service
public class ClientErasureService {

    public static final String EVENT_TYPE = "client.erased";
    static final String AGGREGATE_TYPE = "Client";
    private static final Logger log = LoggerFactory.getLogger(ClientErasureService.class);
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private final ClientRepository clients;
    private final ClientErasureStorePort store;
    private final OnboardingStoragePort storage;
    private final AuditOutboxPort audits;
    private final BusinessEventOutboxRepository businessEvents;
    private final PayloadEncryptionPort encryption;
    private final ClientOperationAuthorizationService authorization;
    private final ClientReservationService reservations;
    private final ActiveAccountQuery activeAccounts;
    private final Clock clock;

    public ClientErasureService(ClientRepository clients, ClientErasureStorePort store,
        OnboardingStoragePort storage, AuditOutboxPort audits, BusinessEventOutboxRepository businessEvents,
        PayloadEncryptionPort encryption, ClientOperationAuthorizationService authorization,
        ClientReservationService reservations, ActiveAccountQuery activeAccounts, Clock clock) {
        this.clients = clients;
        this.store = store;
        this.storage = storage;
        this.audits = audits;
        this.businessEvents = businessEvents;
        this.encryption = encryption;
        this.authorization = authorization;
        this.reservations = reservations;
        this.activeAccounts = activeAccounts;
        this.clock = clock;
    }

    public record Erasure(UUID clientId, Instant erasedAt, boolean alreadyErased) {
    }

    @Transactional
    public Erasure erase(UUID clientId, Actor actor, String correlationId) {
        if (clientId == null || actor == null) {
            throw new IllegalArgumentException("Client ID and actor are required");
        }
        // Live, Admin only; throws ClientForbiddenException for anyone else.
        Actor admin = authorization.reauthorizeErasure(actor, correlationId);
        Client client = clients.findWithLockByLegalEntityIdAndClientId(admin.legalEntityId(), clientId)
            .orElseThrow(DomainException::clientNotFound);
        if (client.isErased()) {
            return new Erasure(clientId, client.erasedAt(), true);
        }
        if (reservations.hasActiveReservations(clientId)) {
            throw DomainException.conflict("Client has an account being opened and cannot be erased");
        }
        if (activeAccounts.hasActiveAccounts(clientId)) {
            throw DomainException.conflict("Client has open accounts; close them before erasing the client");
        }

        Instant now = clock.instant();
        try {
            storage.deleteAll(onboardingPrefix(clientId));
        } catch (RuntimeException failure) {
            throw new DependencyUnavailableException("Document storage unavailable", failure);
        }
        client.erase(now);
        clients.saveAndFlush(client);

        String placeholder = OBJECT_MAPPER.writeValueAsString(new IdsOnly(clientId));
        var erased = store.eraseRecords(client.legalEntityId(), clientId, encryption.encrypt(placeholder),
            encryption.encrypt("erased"));

        audits.append(new AuditEvent(UUID.randomUUID(), "audit:erase:" + clientId, correlationId,
            client.legalEntityId(), admin.userId().toString(), clientId, AuditAction.ERASE,
            AuditOutcome.SUCCESS, now, encryption.encrypt(placeholder)));
        businessEvents.save(new BusinessEventOutbox(EVENT_TYPE, AGGREGATE_TYPE, clientId,
            client.legalEntityId(),
            OBJECT_MAPPER.writeValueAsString(new ErasedPayload(clientId, client.legalEntityId(), now)),
            "client-erased:" + clientId, now));

        log.info("Client {} erased: {} notes, {} reminders, {} documents, {} links, {} audit events and {} "
                + "email recipients redacted, {} unsent emails stopped", clientId, erased.notes(),
            erased.reminders(), erased.documents(), erased.links(), erased.auditEvents(),
            erased.emailRecipients(), erased.unsentEmails());
        return new Erasure(clientId, now, false);
    }

    /** Every onboarding file of the client, including any the database no longer names. */
    static String onboardingPrefix(UUID clientId) {
        return "onboarding/" + clientId + "/";
    }

    private record IdsOnly(UUID clientId) {
    }

    private record ErasedPayload(UUID clientId, String legalEntityId, Instant erasedAt) {
    }
}
