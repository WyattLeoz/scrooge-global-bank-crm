package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.account.ActiveAccountQuery;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAccessPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.EmailFingerprint;
import com.scrooge.crm.clientmanagement.domain.notification.EmailRecipient;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.promotion.AssignmentGuardPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClientService {

    private final AssignmentGuardPort assignmentGuards;
    private final ClientRepository clients;
    private final AuditOutboxPort audits;
    private final NotificationOutboxPort notifications;
    private final PayloadEncryptionPort encryption;
    private final ClientProfilePolicy profilePolicy;
    private final RegionPolicy regionPolicy;
    private final ClientOperationAuthorizationService authorization;
    private final ClientReservationService reservationService;
    private final ActiveAccountQuery activeAccountQuery;
    private final AuditAccessPort auditAccess;
    private final Clock clock;
    private final ZoneId calendarZone;

    public ClientService(
        ClientRepository clients,
        AuditOutboxPort audits,
        NotificationOutboxPort notifications,
        PayloadEncryptionPort encryption,
        ClientProfilePolicy profilePolicy,
        RegionPolicy regionPolicy,
        ClientOperationAuthorizationService authorization,
        ClientReservationService reservationService,
        ActiveAccountQuery activeAccountQuery,
        AuditAccessPort auditAccess,
        Clock clock,
        ZoneId calendarZone,
        AssignmentGuardPort assignmentGuards
    ) {
        this.clients = clients;
        this.assignmentGuards = assignmentGuards;
        this.audits = audits;
        this.notifications = notifications;
        this.encryption = encryption;
        this.profilePolicy = profilePolicy;
        this.regionPolicy = regionPolicy;
        this.authorization = authorization;
        this.reservationService = reservationService;
        this.activeAccountQuery = activeAccountQuery;
        this.auditAccess = auditAccess;
        this.clock = clock;
        this.calendarZone = calendarZone;
    }

    @Transactional
    public Client createClient(CreateClientCommand command, Actor actor, String correlationId) {
        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);
        assignmentGuards.assertCanAssign(actor.legalEntityId(), actor.userId().toString());

        PersonName firstName = PersonName.of(command.firstName(), "firstName");
        PersonName lastName = PersonName.of(command.lastName(), "lastName");

        LocalDate today = LocalDate.now(clock.withZone(calendarZone));
        profilePolicy.validateDateOfBirth(command.dateOfBirth(), today);

        Gender gender = Gender.fromExternalValue(command.gender());
        EmailAddress email = new EmailAddress(command.email());
        PhoneNumber phone = new PhoneNumber(command.phoneNumber());

        PostalAddress rawAddress = new PostalAddress(
            command.address(),
            command.city(),
            command.state(),
            command.country(),
            command.postalCode()
        );
        PostalAddress validatedAddress = regionPolicy.validate(rawAddress);

        ClientProfile profile = new ClientProfile(
            firstName,
            lastName,
            command.dateOfBirth(),
            gender,
            email,
            phone,
            validatedAddress
        );

        if (clients.existsByLegalEntityIdAndEmailNormalized(actor.legalEntityId(), email.value())) {
            throw DomainException.conflict("client with this email already exists in legal entity");
        }
        if (clients.existsByLegalEntityIdAndPhoneCanonical(actor.legalEntityId(), phone.value())) {
            throw DomainException.conflict("client with this phone number already exists in legal entity");
        }

        Instant now = clock.instant();
        ClientId clientId = ClientId.generate();
        Client client = Client.create(clientId, actor.legalEntityId(), actor.userId().toString(), profile, now);
        client = clients.saveAndFlush(client);

        String auditPayload = "{\"clientId\":\"" + clientId.value() + "\"}";
        AuditEvent auditEvent = new AuditEvent(
            UUID.randomUUID(),
            "audit:create:" + clientId.value(),
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId.value(),
            AuditAction.CREATE,
            AuditOutcome.SUCCESS,
            now,
            encryption.encrypt(auditPayload)
        );
        audits.append(auditEvent);

        String addressFingerprint = EmailFingerprint.sha256Hex(email.value());
        EmailRecipient recipient = new EmailRecipient(
            UUID.randomUUID(),
            addressFingerprint,
            encryption.encrypt(email.value())
        );
        EmailEvent emailEvent = new EmailEvent(
            UUID.randomUUID(),
            "email:create:" + clientId.value(),
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId.value(),
            EmailEventType.CLIENT_CREATED,
            now,
            List.of(recipient)
        );
        notifications.append(emailEvent);

        return client;
    }

    @Transactional
    public Client getClient(UUID clientId, Actor actor, String correlationId) {
        Client client = readableClient(clientId, actor);

        Instant now = clock.instant();
        String auditPayload = "{\"clientId\":\"" + clientId + "\"}";
        UUID eventId = UUID.randomUUID();
        AuditEvent auditEvent = new AuditEvent(
            eventId,
            "audit:read:" + clientId + ":" + eventId,
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId,
            AuditAction.READ,
            AuditOutcome.SUCCESS,
            now,
            encryption.encrypt(auditPayload)
        );
        audits.append(auditEvent);

        return client;
    }

    @Transactional(readOnly = true)
    public Page<Client> searchClients(Actor actor, ClientSearchCriteria criteria, Pageable pageable) {
        if (actor == null) {
            throw new IllegalArgumentException("Actor is required");
        }
        if (!actor.isAdministrator() && criteria.owningAgentId() != null) {
            throw new ClientForbiddenException();
        }
        ClientSearchSpecification spec = new ClientSearchSpecification(
            actor.legalEntityId(),
            actor.isAdministrator() ? (criteria.owningAgentId() == null ? null : criteria.owningAgentId().toString()) : actor.userId().toString(),
            criteria
        );
        return clients.findAll(spec, pageable);
    }

    @Transactional(readOnly = true)
    public Page<ClientActivitySummary> getClientActivity(
        UUID clientId,
        Actor actor,
        Pageable pageable,
        String correlationId
    ) {
        if (clientId == null || actor == null) {
            throw new IllegalArgumentException("Client ID and actor are required");
        }
        if (pageable == null) {
            throw new IllegalArgumentException("Pageable is required");
        }

        readableClient(clientId, actor);

        try {
            return auditAccess.findClientActivity(actor.legalEntityId(), clientId, pageable);
        } catch (AuditStoreException exception) {
            throw new DependencyUnavailableException("Shared audit store unavailable", exception);
        }
    }

    private Client readableClient(UUID clientId, Actor actor) {
        return (actor.isAdministrator()
            ? clients.findByLegalEntityIdAndClientIdAndLifecycleNot(actor.legalEntityId(), clientId, ClientLifecycle.DELETED)
            : clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
                actor.legalEntityId(), actor.userId().toString(), clientId, ClientLifecycle.DELETED))
            .orElseThrow(DomainException::clientNotFound);
    }

    @Transactional
    public Client updateClient(UpdateClientCommand command, Actor actor, String correlationId) {
        if (command == null || actor == null) {
            throw new IllegalArgumentException("Command and actor are required");
        }
        if (command.recordVersion() == null) {
            throw new IllegalArgumentException("recordVersion is required");
        }

        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);

        Client client = clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            actor.legalEntityId(),
            actor.userId().toString(),
            command.clientId(),
            ClientLifecycle.DELETED
        ).orElseThrow(DomainException::clientNotFound);

        if (!command.recordVersion().equals(client.recordVersion())) {
            throw DomainException.staleVersion();
        }

        PersonName firstName = PersonName.of(command.firstName(), "firstName");
        PersonName lastName = PersonName.of(command.lastName(), "lastName");
        LocalDate today = LocalDate.now(clock.withZone(calendarZone));
        profilePolicy.validateDateOfBirth(command.dateOfBirth(), today);

        Gender gender = Gender.fromExternalValue(command.gender());
        EmailAddress email = new EmailAddress(command.email());
        PhoneNumber phone = new PhoneNumber(command.phoneNumber());

        PostalAddress rawAddress = new PostalAddress(
            command.address(),
            command.city(),
            command.state(),
            command.country(),
            command.postalCode()
        );
        PostalAddress validatedAddress = regionPolicy.validate(rawAddress);

        ClientProfile newProfile = new ClientProfile(
            firstName,
            lastName,
            command.dateOfBirth(),
            gender,
            email,
            phone,
            validatedAddress
        );

        List<FieldChange> changes = client.detectChanges(newProfile);
        if (changes.isEmpty()) {
            return client;
        }

        if (!email.value().equals(client.emailNormalized())
            && clients.existsByLegalEntityIdAndEmailNormalized(actor.legalEntityId(), email.value())) {
            throw DomainException.conflict("client with this email already exists in legal entity");
        }
        if (!phone.value().equals(client.phoneCanonical())
            && clients.existsByLegalEntityIdAndPhoneCanonical(actor.legalEntityId(), phone.value())) {
            throw DomainException.conflict("client with this phone number already exists in legal entity");
        }

        Instant now = clock.instant();
        String oldEmailNormalized = client.emailNormalized();
        client.applyProfileUpdate(newProfile, now);
        client = clients.saveAndFlush(client);

        StringBuilder changesJson = new StringBuilder("[");
        for (int i = 0; i < changes.size(); i++) {
            FieldChange change = changes.get(i);
            if (i > 0) {
                changesJson.append(",");
            }
            changesJson.append("{\"attribute\":\"")
                .append(escapeJson(change.attribute()))
                .append("\",\"before\":\"")
                .append(escapeJson(change.before()))
                .append("\",\"after\":\"")
                .append(escapeJson(change.after()))
                .append("\"}");
        }
        changesJson.append("]");

        String auditPayload = "{\"clientId\":\"" + client.clientId().value()
            + "\",\"changes\":" + changesJson + "}";
        UUID auditEventId = UUID.randomUUID();
        AuditEvent auditEvent = new AuditEvent(
            auditEventId,
            "audit:update:" + client.clientId().value() + ":" + auditEventId,
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            client.clientId().value(),
            AuditAction.UPDATE,
            AuditOutcome.SUCCESS,
            now,
            encryption.encrypt(auditPayload)
        );
        audits.append(auditEvent);

        List<EmailRecipient> recipients = new ArrayList<>();
        recipients.add(new EmailRecipient(
            UUID.randomUUID(),
            EmailFingerprint.sha256Hex(client.emailNormalized()),
            encryption.encrypt(client.emailNormalized())
        ));
        if (!client.emailNormalized().equals(oldEmailNormalized)) {
            recipients.add(new EmailRecipient(
                UUID.randomUUID(),
                EmailFingerprint.sha256Hex(oldEmailNormalized),
                encryption.encrypt(oldEmailNormalized)
            ));
        }

        UUID emailEventId = UUID.randomUUID();
        EmailEvent emailEvent = new EmailEvent(
            emailEventId,
            "email:update:" + client.clientId().value() + ":" + client.recordVersion(),
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            client.clientId().value(),
            EmailEventType.PROFILE_UPDATED,
            now,
            recipients
        );
        notifications.append(emailEvent);

        return client;
    }

    @Transactional
    public void deleteClient(UUID clientId, Actor actor, String correlationId) {
        if (clientId == null) {
            throw new IllegalArgumentException("clientId is required");
        }
        if (actor == null) {
            throw new IllegalArgumentException("actor is required");
        }

        // Live reauthorization for mutation
        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);

        // Anti-enumeration: must exist, belong to caller's legal entity, owned by agent, and not already DELETED.
        // The row lock is held until commit, so a concurrent reservation waits and then sees DELETED.
        Client client = clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId,
            ClientLifecycle.DELETED
        ).orElseThrow(DomainException::clientNotFound);

        // 1. Guard check: in-flight account creation lifecycle reservations
        if (reservationService.hasActiveReservations(clientId)) {
            throw DomainException.conflict("Client has active account creation reservation in progress");
        }

        // 2. Guard check: active accounts in the combined service's local repository
        if (activeAccountQuery.hasActiveAccounts(clientId)) {
            throw DomainException.conflict("Client has active accounts and cannot be deleted");
        }

        // 3. Mark soft-deleted
        Instant now = clock.instant();
        client.softDelete(now);
        clients.saveAndFlush(client);

        // 4. Atomically record deletion audit event
        String auditPayload = "{\"clientId\":\"" + clientId + "\",\"action\":\"DELETE\"}";
        UUID auditEventId = UUID.randomUUID();
        AuditEvent auditEvent = new AuditEvent(
            auditEventId,
            "audit:delete:" + clientId + ":" + client.recordVersion(),
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId,
            AuditAction.DELETE,
            AuditOutcome.SUCCESS,
            now,
            encryption.encrypt(auditPayload)
        );
        audits.append(auditEvent);

        // 5. Atomically record deletion email notification
        String addressFingerprint = EmailFingerprint.sha256Hex(client.emailNormalized());
        EmailRecipient recipient = new EmailRecipient(
            UUID.randomUUID(),
            addressFingerprint,
            encryption.encrypt(client.emailNormalized())
        );
        UUID emailEventId = UUID.randomUUID();
        EmailEvent emailEvent = new EmailEvent(
            emailEventId,
            "email:delete:" + clientId + ":" + client.recordVersion(),
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId,
            EmailEventType.CLIENT_DELETED,
            now,
            List.of(recipient)
        );
        notifications.append(emailEvent);
    }

    @Transactional(readOnly = true)
    public ClientEligibilityDecision checkEligibility(UUID clientId, String requestingActorId, String legalEntityId) {
        // Delegates to the shared policy so the internal eligibility endpoint and the local
        // account-coordination adapter apply exactly the same rules and reason vocabulary.
        return ClientEligibilityEvaluator.evaluate(
            clientId == null ? Optional.empty() : clients.findByClientId(clientId),
            clientId,
            requestingActorId,
            legalEntityId,
            clock.instant()
        );
    }

    private static String escapeJson(String input) {
        if (input == null) return "";
        return input.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
