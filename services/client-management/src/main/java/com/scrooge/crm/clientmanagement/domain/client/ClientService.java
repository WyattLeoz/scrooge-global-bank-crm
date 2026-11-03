package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.account.ActiveAccountQuery;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAccessPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.client.NricProtectionPort.ProtectedNric;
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
import com.scrooge.crm.clientmanagement.domain.shared.ReplicaReads;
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
import tools.jackson.databind.ObjectMapper;

@Service
public class ClientService {

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    // Never echoes the value, which the caller already has.
    static final String NRIC_CONFLICT = "a client with this NRIC/FIN already exists in this legal entity";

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
    private final NricProtectionPort nricProtection;
    private final ReplicaReads replica;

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
        AssignmentGuardPort assignmentGuards,
        NricProtectionPort nricProtection,
        ReplicaReads replica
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
        this.nricProtection = nricProtection;
        this.replica = replica;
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
        Nric nric = Nric.of(command.nric());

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
        ClientId clientId = ClientId.generate();
        ProtectedNric protectedNric = nricProtection.protect(nric, actor.legalEntityId(), clientId.value());
        if (clients.existsByLegalEntityIdAndNricHmac(actor.legalEntityId(), protectedNric.hmac())) {
            throw DomainException.conflict(NRIC_CONFLICT);
        }

        Instant now = clock.instant();
        Client client = Client.create(clientId, actor.legalEntityId(), actor.userId().toString(), profile, now);
        client.recordNric(protectedNric);
        client = clients.saveAndFlush(client);

        String auditPayload = changePayload(clientId.value(), client.profileFields(false));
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

    /**
     * Searches on the Aurora reader ({@link ReplicaReads}): a client created or changed in the last few
     * seconds may not be listed yet. Opening a client reads the writer.
     */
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
        return replica.read(() -> clients.findAll(spec, pageable));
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
        ProtectedNric newNric = command.nric() == null
            ? null
            : nricProtection.protect(Nric.of(command.nric()), client.legalEntityId(), client.clientId().value());

        ClientProfile newProfile = new ClientProfile(
            firstName,
            lastName,
            command.dateOfBirth(),
            gender,
            email,
            phone,
            validatedAddress
        );

        List<FieldChange> changes = new ArrayList<>(client.detectChanges(newProfile));
        changes.addAll(client.detectNricChange(newNric));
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
        if (client.nricDiffers(newNric)
            && clients.existsByLegalEntityIdAndNricHmac(actor.legalEntityId(), newNric.hmac())) {
            throw DomainException.conflict(NRIC_CONFLICT);
        }

        Instant now = clock.instant();
        String oldEmailNormalized = client.emailNormalized();
        client.applyProfileUpdate(newProfile, client.nricDiffers(newNric) ? newNric : null, now);
        client = clients.saveAndFlush(client);

        String auditPayload = changePayload(client.clientId().value(), changes);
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

        // 3. Mark soft-deleted, keeping what the record held for the audit
        Instant now = clock.instant();
        List<FieldChange> removed = client.profileFields(true);
        client.softDelete(now);
        clients.saveAndFlush(client);

        // 4. Atomically record deletion audit event
        String auditPayload = changePayload(clientId, removed);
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

    /** The encrypted audit payload: each changed field's value before and after, null where absent. */
    private static String changePayload(UUID clientId, List<FieldChange> changes) {
        return OBJECT_MAPPER.writeValueAsString(new ChangePayload(clientId, changes));
    }

    private record ChangePayload(UUID clientId, List<FieldChange> changes) { }
}
