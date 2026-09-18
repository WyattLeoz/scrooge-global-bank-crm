package com.scrooge.crm.clientmanagement.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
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
