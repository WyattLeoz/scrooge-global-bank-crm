package com.scrooge.crm.clientmanagement.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ClientService {

    private final ClientRepository clients;
    private final AuditOutboxPort audits;
    private final NotificationOutboxPort notifications;
    private final PayloadEncryptionPort encryption;
    private final ClientProfilePolicy profilePolicy;
    private final RegionPolicy regionPolicy;
    private final ClientOperationAuthorizationService authorization;
    private final ClientReservationService reservationService;
    private final AccountManagementPort accountManagementPort;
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
        AccountManagementPort accountManagementPort,
        AuditAccessPort auditAccess,
        Clock clock,
        ZoneId calendarZone
    ) {
        this.clients = clients;
        this.audits = audits;
        this.notifications = notifications;
        this.encryption = encryption;
        this.profilePolicy = profilePolicy;
        this.regionPolicy = regionPolicy;
        this.authorization = authorization;
        this.reservationService = reservationService;
        this.accountManagementPort = accountManagementPort;
        this.auditAccess = auditAccess;
        this.clock = clock;
        this.calendarZone = calendarZone;
    }

    @Transactional
    public Client createClient(CreateClientCommand command, Actor actor, String correlationId) {
        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);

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
            throw new ClientConflictException("email", "client with this email already exists in legal entity");
        }
        if (clients.existsByLegalEntityIdAndPhoneCanonical(actor.legalEntityId(), phone.value())) {
            throw new ClientConflictException("phoneNumber", "client with this phone number already exists in legal entity");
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

        String addressFingerprint = sha256Hex(email.value());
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
        Client client = clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId,
            ClientLifecycle.DELETED
        ).orElseThrow(ClientNotFoundException::new);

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
        ClientSearchSpecification spec = new ClientSearchSpecification(
            actor.legalEntityId(),
            actor.userId().toString(),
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

        clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            actor.legalEntityId(),
            actor.userId().toString(),
            clientId,
            ClientLifecycle.DELETED
        ).orElseThrow(ClientNotFoundException::new);

        try {
            return auditAccess.findClientActivity(actor.legalEntityId(), clientId, pageable);
        } catch (AuditStoreException exception) {
            throw new DependencyUnavailableException("Shared audit store unavailable", exception);
        }
    }

    @Transactional
    public Client verifyClient(VerifyClientCommand command, Actor actor, String correlationId) {
        if (command == null || actor == null) {
            throw new IllegalArgumentException("Command and actor are required");
        }

        authorization.reauthorizeMutation(actor, actor.legalEntityId(), correlationId);

        Client client = clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            actor.legalEntityId(),
            actor.userId().toString(),
            command.clientId(),
            ClientLifecycle.DELETED
        ).orElseThrow(ClientNotFoundException::new);

        if (client.verificationStatus() == VerificationStatus.APPROVED) {
            return client;
        }

        if (command.expectedVersion() != null && !command.expectedVersion().equals(client.recordVersion())) {
            throw new StaleClientVersionException();
        }

        Instant now = clock.instant();
        client.verify(actor.userId().toString(), now);
        client = clients.saveAndFlush(client);

        String auditPayload = "{\"clientId\":\"" + client.clientId().value()
            + "\",\"verificationStatus\":\"APPROVED\",\"lifecycle\":\"ACTIVE\",\"verifiedBy\":\""
            + actor.userId().toString() + "\",\"verifiedProfileVersion\":" + client.verifiedProfileVersion() + "}";
        UUID auditEventId = UUID.randomUUID();
        AuditEvent auditEvent = new AuditEvent(
            auditEventId,
            "audit:verify:" + client.clientId().value() + ":" + auditEventId,
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            client.clientId().value(),
            AuditAction.VERIFY,
            AuditOutcome.SUCCESS,
            now,
            encryption.encrypt(auditPayload)
        );
        audits.append(auditEvent);

        String addressFingerprint = sha256Hex(client.emailNormalized());
        EmailRecipient recipient = new EmailRecipient(
            UUID.randomUUID(),
            addressFingerprint,
            encryption.encrypt(client.emailNormalized())
        );
        UUID emailEventId = UUID.randomUUID();
        EmailEvent emailEvent = new EmailEvent(
            emailEventId,
            "email:verify:" + client.clientId().value() + ":" + client.verifiedProfileVersion(),
            correlationId,
            actor.legalEntityId(),
            actor.userId().toString(),
            client.clientId().value(),
            EmailEventType.VERIFICATION_CHANGED,
            now,
            List.of(recipient)
        );
        notifications.append(emailEvent);

        return client;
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
        ).orElseThrow(ClientNotFoundException::new);

        if (!command.recordVersion().equals(client.recordVersion())) {
            throw new StaleClientVersionException();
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
            throw new ClientConflictException("email", "client with this email already exists in legal entity");
        }
        if (!phone.value().equals(client.phoneCanonical())
            && clients.existsByLegalEntityIdAndPhoneCanonical(actor.legalEntityId(), phone.value())) {
            throw new ClientConflictException("phoneNumber", "client with this phone number already exists in legal entity");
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
            sha256Hex(client.emailNormalized()),
            encryption.encrypt(client.emailNormalized())
        ));
        if (!client.emailNormalized().equals(oldEmailNormalized)) {
            recipients.add(new EmailRecipient(
                UUID.randomUUID(),
                sha256Hex(oldEmailNormalized),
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
        ).orElseThrow(ClientNotFoundException::new);

        // 1. Guard check: in-flight account creation lifecycle reservations
        if (reservationService.hasActiveReservations(clientId)) {
            throw new ClientConflictException("Client has active account creation reservation in progress");
        }

        // 2. Guard check: Account Management active accounts count
        AccountSummary summary = accountManagementPort.getAccountSummary(clientId, actor.legalEntityId());
        if (summary != null && summary.hasActiveAccounts()) {
            throw new ClientConflictException("Client has active accounts and cannot be deleted");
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
        String addressFingerprint = sha256Hex(client.emailNormalized());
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
        if (clientId == null) {
            throw new IllegalArgumentException("clientId is required");
        }
        if (requestingActorId == null || requestingActorId.isBlank()) {
            throw new IllegalArgumentException("requestingActorId is required");
        }
        if (legalEntityId == null || legalEntityId.isBlank()) {
            throw new IllegalArgumentException("legalEntityId is required");
        }

        Instant now = clock.instant();

        var clientOpt = clients.findByClientId(clientId);
        if (clientOpt.isEmpty()) {
            return ClientEligibilityDecision.ineligible(
                clientId, legalEntityId, null, null, "CLIENT_NOT_FOUND", now
            );
        }

        Client client = clientOpt.get();

        // 1. Legal Entity check: cross-entity requests must not leak lifecycle or verification details
        if (!legalEntityId.equals(client.legalEntityId())) {
            return ClientEligibilityDecision.ineligible(
                clientId, legalEntityId, null, null, "ENTITY_MISMATCH", now
            );
        }

        // 2. Ownership check: cross-agent requests must not leak lifecycle or verification details
        if (!requestingActorId.equals(client.owningAgentId())) {
            return ClientEligibilityDecision.ineligible(
                clientId, legalEntityId, null, null, "OWNERSHIP_MISMATCH", now
            );
        }

        String lifecycle = client.lifecycle().name();
        String verificationStatus = client.verificationStatus().name();

        // 3. Lifecycle check: deleted
        if (client.lifecycle() == ClientLifecycle.DELETED) {
            return ClientEligibilityDecision.ineligible(
                clientId, legalEntityId, lifecycle, verificationStatus, "CLIENT_DELETED", now
            );
        }

        // 4. Lifecycle check: inactive
        if (client.lifecycle() == ClientLifecycle.INACTIVE) {
            return ClientEligibilityDecision.ineligible(
                clientId, legalEntityId, lifecycle, verificationStatus, "CLIENT_INACTIVE", now
            );
        }

        // 5. Verification status check: must be APPROVED
        if (client.verificationStatus() != VerificationStatus.APPROVED) {
            return ClientEligibilityDecision.ineligible(
                clientId, legalEntityId, lifecycle, verificationStatus, "CLIENT_UNVERIFIED", now
            );
        }

        // 6. All criteria passed: eligible
        return ClientEligibilityDecision.eligible(
            clientId, legalEntityId, lifecycle, verificationStatus, now
        );
    }


    private static String escapeJson(String input) {
        if (input == null) return "";
        return input.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String sha256Hex(String input) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 algorithm not found", exception);
        }
    }
}
