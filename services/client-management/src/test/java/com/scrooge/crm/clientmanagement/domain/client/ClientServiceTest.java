package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.account.ActiveAccountQuery;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAccessPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuditStoreException;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientActivitySummary;
import com.scrooge.crm.clientmanagement.domain.client.ClientEligibilityDecision;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfilePolicy;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.ClientReservationService;
import com.scrooge.crm.clientmanagement.domain.client.ClientSearchCriteria;
import com.scrooge.crm.clientmanagement.domain.client.ClientService;
import com.scrooge.crm.clientmanagement.domain.client.ClientValidationException;
import com.scrooge.crm.clientmanagement.domain.client.CreateClientCommand;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.RegionPolicy;
import com.scrooge.crm.clientmanagement.domain.client.SingaporeRegionPolicy;
import com.scrooge.crm.clientmanagement.domain.client.UpdateClientCommand;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ClientServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");
    private static final ZoneId SG_ZONE = ZoneId.of("Asia/Singapore");
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";

    private final ClientRepository clients = mock(ClientRepository.class);
    private final AuditOutboxPort audits = mock(AuditOutboxPort.class);
    private final NotificationOutboxPort notifications = mock(NotificationOutboxPort.class);
    private final PayloadEncryptionPort encryption = mock(PayloadEncryptionPort.class);
    private final ClientProfilePolicy profilePolicy = new ClientProfilePolicy();
    private final RegionPolicy regionPolicy = new SingaporeRegionPolicy("Singapore", "Singapore");
    private final ClientOperationAuthorizationService authorization = mock(ClientOperationAuthorizationService.class);
    private final ClientReservationService reservationService = mock(ClientReservationService.class);
    private final ActiveAccountQuery activeAccountQuery = mock(ActiveAccountQuery.class);
    private final AuditAccessPort auditAccess = mock(AuditAccessPort.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final FakeNricProtection nricProtection = new FakeNricProtection();

    private final ClientService service = new ClientService(
        clients,
        audits,
        notifications,
        encryption,
        profilePolicy,
        regionPolicy,
        authorization,
        reservationService,
        activeAccountQuery,
        auditAccess,
        clock,
        SG_ZONE,
        mock(com.scrooge.crm.clientmanagement.domain.promotion.AssignmentGuardPort.class),
        nricProtection,
        com.scrooge.crm.clientmanagement.domain.shared.ReplicaReads.direct()
    );
    @BeforeEach
    void setupMocks() {
        when(encryption.encrypt(any(byte[].class))).thenAnswer(invocation -> {
            byte[] bytes = invocation.getArgument(0);
            return new EncryptedPayload("test-key", bytes);
        });
        when(encryption.encrypt(any(String.class))).thenAnswer(invocation -> {
            String str = invocation.getArgument(0);
            return new EncryptedPayload("test-key", str.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        });
        when(clients.saveAndFlush(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void createsInactiveUnverifiedClientWithOutboxEvents() {
        CreateClientCommand command = validCommand();
        Actor actor = actor();

        Client created = service.createClient(command, actor, "req-corr-1");

        assertThat(created.clientId()).isNotNull();
        assertThat(created.legalEntityId()).isEqualTo(LEGAL_ENTITY_ID);
        assertThat(created.owningAgentId()).isEqualTo(AGENT_USER_ID.toString());
        assertThat(created.firstName()).isEqualTo("Jane");
        assertThat(created.lastName()).isEqualTo("Tan");
        assertThat(created.emailNormalized()).isEqualTo("jane.tan@example.com");
        assertThat(created.phoneCanonical()).isEqualTo("+6581234567");
        assertThat(created.lifecycle()).isEqualTo(ClientLifecycle.INACTIVE);
        assertThat(created.verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(created.createdAt()).isEqualTo(NOW);
        assertThat(created.updatedAt()).isEqualTo(NOW);

        verify(authorization).reauthorizeMutation(actor, LEGAL_ENTITY_ID, "req-corr-1");
        verify(clients).saveAndFlush(any(Client.class));

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        AuditEvent audit = auditCaptor.getValue();
        assertThat(audit.action()).isEqualTo(AuditAction.CREATE);
        assertThat(audit.outcome()).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(audit.actorId()).isEqualTo(AGENT_USER_ID.toString());
        assertThat(audit.clientId()).isEqualTo(created.clientId().value());
        assertThat(audit.legalEntityId()).isEqualTo(LEGAL_ENTITY_ID);

        ArgumentCaptor<EmailEvent> emailCaptor = ArgumentCaptor.forClass(EmailEvent.class);
        verify(notifications).append(emailCaptor.capture());
        EmailEvent email = emailCaptor.getValue();
        assertThat(email.eventType()).isEqualTo(EmailEventType.CLIENT_CREATED);
        assertThat(email.clientId()).isEqualTo(created.clientId().value());
        assertThat(email.recipients()).hasSize(1);
        assertThat(email.recipients().getFirst().addressFingerprint()).hasSize(64);
    }

    @Test
    void duplicateNormalizedEmailThrowsConflict() {
        when(clients.existsByLegalEntityIdAndEmailNormalized(LEGAL_ENTITY_ID, "jane.tan@example.com"))
            .thenReturn(true);

        assertThatThrownBy(() -> service.createClient(validCommand(), actor(), "req-corr-2"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("email")
            .hasMessageContaining("email");
    }

    @Test
    void duplicateCanonicalPhoneThrowsConflict() {
        when(clients.existsByLegalEntityIdAndPhoneCanonical(LEGAL_ENTITY_ID, "+6581234567"))
            .thenReturn(true);

        assertThatThrownBy(() -> service.createClient(validCommand(), actor(), "req-corr-3"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("phone number")
            .hasMessageContaining("phone");
    }

    @Test
    void underageClientThrowsValidationException() {
        CreateClientCommand command = new CreateClientCommand(
            "Jane", "Tan", LocalDate.of(2015, 1, 1), "Female",
            "jane@example.com", "+6581234567", "10 Marina Blvd", "Singapore", "Singapore", "Singapore", "018983",
            "S1234567D"
        );

        assertThatThrownBy(() -> service.createClient(command, actor(), "req-corr-4"))
            .isInstanceOf(ClientValidationException.class)
            .hasMessageContaining("18");
    }

    @Test
    void nonSingaporeRegionThrowsValidationException() {
        CreateClientCommand command = new CreateClientCommand(
            "Jane", "Tan", LocalDate.of(1990, 1, 1), "Female",
            "jane@example.com", "+6581234567", "10 Marina Blvd", "Singapore", "Selangor", "Malaysia", "018983",
            "S1234567D"
        );

        assertThatThrownBy(() -> service.createClient(command, actor(), "req-corr-5"))
            .isInstanceOf(ClientValidationException.class);
    }

    @Test
    void retrievesClientProfileAndAppendsReadAuditWithoutEmail() {
        ClientId clientId = ClientId.generate();
        ClientProfile profile = new ClientProfile(
            PersonName.of("Jane", "firstName"),
            PersonName.of("Tan", "lastName"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane.tan@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Blvd", "Singapore", "Singapore", "Singapore", "018983")
        );
        Client existing = Client.create(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), profile, NOW);

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId.value(), ClientLifecycle.DELETED
        )).thenReturn(Optional.of(existing));

        Client result = service.getClient(clientId.value(), actor(), "req-read-1");

        assertThat(result).isSameAs(existing);

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        AuditEvent audit = auditCaptor.getValue();
        assertThat(audit.action()).isEqualTo(AuditAction.READ);
        assertThat(audit.outcome()).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(audit.actorId()).isEqualTo(AGENT_USER_ID.toString());
        assertThat(audit.clientId()).isEqualTo(clientId.value());
        assertThat(audit.legalEntityId()).isEqualTo(LEGAL_ENTITY_ID);

        verifyNoInteractions(notifications);
    }

    @Test
    void getClientThrowsClientNotFoundWhenNotOwnedOrDeletedOrUnknown() {
        UUID clientId = UUID.randomUUID();
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getClient(clientId, actor(), "req-read-2"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CLIENT_NOT_FOUND)
            .hasMessage("Client was not found");

        verifyNoInteractions(audits);
        verifyNoInteractions(notifications);
    }

    @Test
    void searchClientsDelegatesToRepositoryWithSpecificationAndPageable() {
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        Client client = Client.create(
            new ClientId(UUID.randomUUID()),
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );
        org.springframework.data.domain.Page<Client> expectedPage = new org.springframework.data.domain.PageImpl<>(
            java.util.List.of(client), pageable, 1
        );

        when(clients.findAll(any(org.springframework.data.jpa.domain.Specification.class), any(org.springframework.data.domain.Pageable.class)))
            .thenReturn(expectedPage);

        ClientSearchCriteria criteria = new ClientSearchCriteria("Jane", ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED);
        org.springframework.data.domain.Page<Client> result = service.searchClients(actor(), criteria, pageable);

        assertThat(result.getContent()).containsExactly(client);
        assertThat(result.getTotalElements()).isEqualTo(1);
        verifyNoInteractions(audits);
        verifyNoInteractions(notifications);
    }

    @Test
    void searchClientsThrowsWhenActorIsNull() {
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        assertThatThrownBy(() -> service.searchClients(null, ClientSearchCriteria.empty(), pageable))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Actor is required");
    }

    @Test
    void searchCriteriaRejectsDeletedLifecycleAndOverlongQuery() {
        assertThatThrownBy(() -> new ClientSearchCriteria("a".repeat(101), null, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Search query must not exceed 100 characters");

        assertThatThrownBy(() -> new ClientSearchCriteria("valid", ClientLifecycle.DELETED, null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Querying soft-deleted clients is not permitted");
    }

    @Test
    void updateClientWithChangesPersistsClientAndEmitsAuditAndEmail() {
        UUID clientId = UUID.randomUUID();
        Client client = Client.create(
            new ClientId(clientId),
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            clientId,
            ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));

        UpdateClientCommand command = new UpdateClientCommand(
            clientId,
            0L,
            "Jane",
            "Tan",
            LocalDate.of(1990, 1, 15),
            "Female",
            "jane.tan@example.com",
            "+6587654321",
            "20 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018983",
            null
        );

        Client updated = service.updateClient(command, actor(), "req-update-1");

        assertThat(updated.phoneCanonical()).isEqualTo("+6587654321");
        assertThat(updated.address()).isEqualTo("20 Marina Boulevard");
        verify(authorization).reauthorizeMutation(actor(), LEGAL_ENTITY_ID, "req-update-1");

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        AuditEvent audit = auditCaptor.getValue();
        assertThat(audit.action()).isEqualTo(AuditAction.UPDATE);
        assertThat(audit.outcome()).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(audit.clientId()).isEqualTo(clientId);

        ArgumentCaptor<EmailEvent> emailCaptor = ArgumentCaptor.forClass(EmailEvent.class);
        verify(notifications).append(emailCaptor.capture());
        EmailEvent email = emailCaptor.getValue();
        assertThat(email.eventType()).isEqualTo(EmailEventType.PROFILE_UPDATED);
        assertThat(email.clientId()).isEqualTo(clientId);
        assertThat(email.recipients()).hasSize(1);
    }

    @Test
    void updateClientWithEmailChangeEmitsNotificationToBothOldAndNewAddresses() {
        UUID clientId = UUID.randomUUID();
        Client client = Client.create(
            new ClientId(clientId),
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            clientId,
            ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));

        UpdateClientCommand command = new UpdateClientCommand(
            clientId,
            0L,
            "Jane",
            "Tan",
            LocalDate.of(1990, 1, 15),
            "Female",
            "jane.new@example.com",
            "+6581234567",
            "10 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018983",
            null
        );

        Client updated = service.updateClient(command, actor(), "req-update-email");

        assertThat(updated.emailNormalized()).isEqualTo("jane.new@example.com");

        ArgumentCaptor<EmailEvent> emailCaptor = ArgumentCaptor.forClass(EmailEvent.class);
        verify(notifications).append(emailCaptor.capture());
        EmailEvent email = emailCaptor.getValue();
        assertThat(email.eventType()).isEqualTo(EmailEventType.PROFILE_UPDATED);
        assertThat(email.recipients()).hasSize(2);
    }

    @Test
    void updateClientNormalizedNoOpProducesZeroAuditAndZeroEmail() {
        UUID clientId = UUID.randomUUID();
        Client client = Client.create(
            new ClientId(clientId),
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            clientId,
            ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));

        UpdateClientCommand command = new UpdateClientCommand(
            clientId,
            0L,
            "  Jane  ",
            "  Tan  ",
            LocalDate.of(1990, 1, 15),
            "Female",
            "JANE.TAN@EXAMPLE.COM",
            "+6581234567",
            "10 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018983",
            null
        );

        Client result = service.updateClient(command, actor(), "req-update-noop");

        assertThat(result).isSameAs(client);
        verify(authorization).reauthorizeMutation(actor(), LEGAL_ENTITY_ID, "req-update-noop");
        verifyNoInteractions(audits);
        verifyNoInteractions(notifications);
    }

    @Test
    void updateClientStaleVersionThrowsConflict() {
        UUID clientId = UUID.randomUUID();
        Client client = Client.create(
            new ClientId(clientId),
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            clientId,
            ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));

        UpdateClientCommand command = new UpdateClientCommand(
            clientId,
            99L,
            "Jane",
            "Tan",
            LocalDate.of(1990, 1, 15),
            "Female",
            "jane.tan@example.com",
            "+6581234567",
            "10 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018983",
            null
        );

        assertThatThrownBy(() -> service.updateClient(command, actor(), "req-update-stale"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.STALE_VERSION);
        verifyNoInteractions(audits);
        verifyNoInteractions(notifications);
    }

    @Test
    void updateClientEmailConflictThrowsConflict() {
        UUID clientId = UUID.randomUUID();
        Client client = Client.create(
            new ClientId(clientId),
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            clientId,
            ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));
        when(clients.existsByLegalEntityIdAndEmailNormalized(LEGAL_ENTITY_ID, "taken@example.com"))
            .thenReturn(true);

        UpdateClientCommand command = new UpdateClientCommand(
            clientId,
            0L,
            "Jane",
            "Tan",
            LocalDate.of(1990, 1, 15),
            "Female",
            "taken@example.com",
            "+6581234567",
            "10 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018983",
            null
        );

        assertThatThrownBy(() -> service.updateClient(command, actor(), "req-update-conflict"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT);
        verifyNoInteractions(audits);
        verifyNoInteractions(notifications);
    }

    @Test
    void updateClientPreservesApprovedStatus() {
        UUID clientId = UUID.randomUUID();
        Client client = Client.create(
            new ClientId(clientId),
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );
        client.verify(AGENT_USER_ID.toString(), NOW);

        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID,
            AGENT_USER_ID.toString(),
            clientId,
            ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));

        UpdateClientCommand command = new UpdateClientCommand(
            clientId,
            0L,
            "Janet",
            "Tan",
            LocalDate.of(1990, 1, 15),
            "Female",
            "jane.tan@example.com",
            "+6581234567",
            "10 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018983",
            null
        );

        Client updated = service.updateClient(command, actor(), "req-update-approved");

        assertThat(updated.verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
        assertThat(updated.lifecycle()).isEqualTo(ClientLifecycle.INACTIVE);
        assertThat(updated.verifiedProfileVersion()).isNull();
        assertThat(updated.firstName()).isEqualTo("Janet");
    }

    @Test
    void checkEligibilityReturnsEligibleWhenActiveAndApproved() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString());
        client.verify(AGENT_USER_ID.toString(), NOW);
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        ClientEligibilityDecision decision = service.checkEligibility(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        assertThat(decision.eligible()).isTrue();
        assertThat(decision.clientId()).isEqualTo(clientId);
        assertThat(decision.legalEntityId()).isEqualTo(LEGAL_ENTITY_ID);
        assertThat(decision.lifecycle()).isEqualTo("ACTIVE");
        assertThat(decision.verificationStatus()).isEqualTo("APPROVED");
        assertThat(decision.reason()).isNull();
        assertThat(decision.checkedAt()).isEqualTo(NOW);
    }

    @Test
    void checkEligibilityReturnsIneligibleWhenClientNotFound() {
        UUID clientId = UUID.randomUUID();
        when(clients.findByClientId(clientId)).thenReturn(Optional.empty());

        ClientEligibilityDecision decision = service.checkEligibility(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        assertThat(decision.eligible()).isFalse();
        assertThat(decision.reason()).isEqualTo("CLIENT_NOT_FOUND");
        assertThat(decision.lifecycle()).isNull();
        assertThat(decision.verificationStatus()).isNull();
    }

    @Test
    void checkEligibilityReturnsIneligibleWhenEntityMismatch() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, "OTHER-ENTITY", AGENT_USER_ID.toString());
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        ClientEligibilityDecision decision = service.checkEligibility(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        assertThat(decision.eligible()).isFalse();
        assertThat(decision.reason()).isEqualTo("ENTITY_MISMATCH");
        assertThat(decision.lifecycle()).isNull();
        assertThat(decision.verificationStatus()).isNull();
    }

    @Test
    void checkEligibilityReturnsIneligibleWhenOwnershipMismatch() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, LEGAL_ENTITY_ID, "other-agent-id");
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        ClientEligibilityDecision decision = service.checkEligibility(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        assertThat(decision.eligible()).isFalse();
        assertThat(decision.reason()).isEqualTo("OWNERSHIP_MISMATCH");
        assertThat(decision.lifecycle()).isNull();
        assertThat(decision.verificationStatus()).isNull();
    }

    @Test
    void checkEligibilityReturnsIneligibleWhenClientDeleted() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString());
        client.verify(AGENT_USER_ID.toString(), NOW);
        client.softDelete(NOW);
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        ClientEligibilityDecision decision = service.checkEligibility(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        assertThat(decision.eligible()).isFalse();
        assertThat(decision.reason()).isEqualTo("CLIENT_DELETED");
        assertThat(decision.lifecycle()).isEqualTo("DELETED");
        assertThat(decision.verificationStatus()).isEqualTo("APPROVED");
    }

    @Test
    void checkEligibilityReturnsIneligibleWhenClientUnverified() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString());
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client));

        ClientEligibilityDecision decision = service.checkEligibility(clientId, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);

        assertThat(decision.eligible()).isFalse();
        assertThat(decision.reason()).isEqualTo("CLIENT_INACTIVE");
        assertThat(decision.lifecycle()).isEqualTo("INACTIVE");
        assertThat(decision.verificationStatus()).isEqualTo("UNVERIFIED");
    }

    private Client createSampleClient(UUID clientId, String legalEntityId, String owningAgentId) {
        return Client.create(
            new ClientId(clientId),
            legalEntityId,
            owningAgentId,
            new ClientProfile(
                new PersonName("Jane"),
                new PersonName("Tan"),
                LocalDate.of(1990, 1, 15),
                Gender.FEMALE,
                new EmailAddress("jane.tan@example.com"),
                new PhoneNumber("+6581234567"),
                new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
            ),
            NOW
        );
    }

    @Test
    void deleteClient_success_marksDeletedAndEmitsOutboxEvents() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString());
        client.verify(AGENT_USER_ID.toString(), NOW);

        when(clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));
        when(reservationService.hasActiveReservations(clientId)).thenReturn(false);
        when(activeAccountQuery.hasActiveAccounts(clientId)).thenReturn(false);

        service.deleteClient(clientId, actor(), "req-delete-1");

        assertThat(client.lifecycle()).isEqualTo(ClientLifecycle.DELETED);
        assertThat(client.deletedAt()).isEqualTo(NOW);
        verify(clients).saveAndFlush(client);

        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        AuditEvent audit = auditCaptor.getValue();
        assertThat(audit.action()).isEqualTo(AuditAction.DELETE);
        assertThat(audit.outcome()).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(audit.clientId()).isEqualTo(clientId);

        ArgumentCaptor<EmailEvent> emailCaptor = ArgumentCaptor.forClass(EmailEvent.class);
        verify(notifications).append(emailCaptor.capture());
        EmailEvent email = emailCaptor.getValue();
        assertThat(email.eventType()).isEqualTo(EmailEventType.CLIENT_DELETED);
        assertThat(email.clientId()).isEqualTo(clientId);
        assertThat(email.recipients()).hasSize(1);
    }

    @Test
    void deleteClient_inFlightReservation_throwsConflict() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString());

        when(clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));
        when(reservationService.hasActiveReservations(clientId)).thenReturn(true);

        assertThatThrownBy(() -> service.deleteClient(clientId, actor(), "req-delete-2"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("reservation");

        assertThat(client.lifecycle()).isNotEqualTo(ClientLifecycle.DELETED);
        verify(audits, never()).append(any());
        verify(notifications, never()).append(any());
    }

    @Test
    void deleteClient_activeAccounts_throwsConflict() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString());

        when(clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));
        when(reservationService.hasActiveReservations(clientId)).thenReturn(false);
        when(activeAccountQuery.hasActiveAccounts(clientId)).thenReturn(true);

        assertThatThrownBy(() -> service.deleteClient(clientId, actor(), "req-delete-3"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("active accounts");

        assertThat(client.lifecycle()).isNotEqualTo(ClientLifecycle.DELETED);
        verify(audits, never()).append(any());
        verify(notifications, never()).append(any());
    }

    @Test
    void deleteClient_activeAccountQueryUnavailable_throwsDependencyUnavailable() {
        UUID clientId = UUID.randomUUID();
        Client client = createSampleClient(clientId, LEGAL_ENTITY_ID, AGENT_USER_ID.toString());

        when(clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));
        when(reservationService.hasActiveReservations(clientId)).thenReturn(false);
        when(activeAccountQuery.hasActiveAccounts(clientId))
            .thenThrow(new DependencyUnavailableException("Active account query"));

        assertThatThrownBy(() -> service.deleteClient(clientId, actor(), "req-delete-4"))
            .isInstanceOf(DependencyUnavailableException.class);

        assertThat(client.lifecycle()).isNotEqualTo(ClientLifecycle.DELETED);
        verify(audits, never()).append(any());
        verify(notifications, never()).append(any());
    }

    @Test
    void deleteClient_notFoundOrAlreadyDeleted_throwsNotFound() {
        UUID clientId = UUID.randomUUID();
        when(clients.findWithLockByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.deleteClient(clientId, actor(), "req-delete-5"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CLIENT_NOT_FOUND);

        verify(audits, never()).append(any());
        verify(notifications, never()).append(any());
    }

    @Test
    void getClientActivity_ownerSuccess_returnsActivityPage() {
        UUID clientId = UUID.randomUUID();
        Client client = validClient(clientId);
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));

        ClientActivitySummary summary = new ClientActivitySummary(
            UUID.randomUUID(),
            clientId,
            AGENT_USER_ID.toString(),
            AuditAction.CREATE,
            AuditOutcome.SUCCESS,
            NOW,
            "req-activity-1"
        );
        org.springframework.data.domain.Page<ClientActivitySummary> expectedPage =
            new org.springframework.data.domain.PageImpl<>(java.util.List.of(summary));
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);

        when(auditAccess.findClientActivity(LEGAL_ENTITY_ID, clientId, pageable))
            .thenReturn(expectedPage);

        org.springframework.data.domain.Page<ClientActivitySummary> result =
            service.getClientActivity(clientId, actor(), pageable, "req-activity-1");

        assertThat(result).isSameAs(expectedPage);
        verify(auditAccess).findClientActivity(LEGAL_ENTITY_ID, clientId, pageable);
    }

    @Test
    void getClientActivity_unownedOrDeletedClient_throwsClientNotFound() {
        UUID clientId = UUID.randomUUID();
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.empty());

        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);

        assertThatThrownBy(() -> service.getClientActivity(clientId, actor(), pageable, "req-activity-2"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CLIENT_NOT_FOUND);

        verifyNoInteractions(auditAccess);
    }

    @Test
    void getClientActivity_auditStoreFailure_mapsToDependencyUnavailableException() {
        UUID clientId = UUID.randomUUID();
        Client client = validClient(clientId);
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED
        )).thenReturn(Optional.of(client));

        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(0, 20);
        when(auditAccess.findClientActivity(LEGAL_ENTITY_ID, clientId, pageable))
            .thenThrow(new AuditStoreException("Shared audit owner outage"));

        assertThatThrownBy(() -> service.getClientActivity(clientId, actor(), pageable, "req-activity-3"))
            .isInstanceOf(DependencyUnavailableException.class)
            .hasMessageContaining("Shared audit store unavailable");
    }

    private Client validClient(UUID clientId) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane.tan@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        return Client.create(new ClientId(clientId), LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), profile, NOW);
    }

    private CreateClientCommand validCommand() {
        return new CreateClientCommand(
            "Jane",
            "Tan",
            LocalDate.of(1990, 1, 15),
            "Female",
            "jane.tan@example.com",
            "+6581234567",
            "10 Marina Boulevard",
            "Singapore",
            "Singapore",
            "Singapore",
            "018983",
            "S1234567D"
        );
    }

    private Actor actor() {
        return new Actor(
            "agent-cognito-sub",
            "refresh-family-1",
            NOW.minusSeconds(60),
            "frontend-client",
            Set.of("client-management/clients.write"),
            AGENT_USER_ID,
            LEGAL_ENTITY_ID
        );
    }

    @Test
    void createRequiresAValidNricAndNeverEchoesIt() {
        assertThatThrownBy(() -> service.createClient(withNric(null), actor(), "req-nric-1"))
            .isInstanceOf(ClientValidationException.class)
            .hasFieldOrPropertyWithValue("field", "nric")
            .hasMessage("nric is required");
        assertThatThrownBy(() -> service.createClient(withNric("S1234567A"), actor(), "req-nric-2"))
            .isInstanceOf(ClientValidationException.class)
            .hasFieldOrPropertyWithValue("field", "nric")
            .hasMessage("nric must be a valid NRIC or FIN");
        verify(clients, never()).saveAndFlush(any(Client.class));
    }

    @Test
    void createStoresTheNricProtectedAndAuditsOnlyItsMask() {
        Client created = service.createClient(withNric(" s1234567d "), actor(), "req-nric-3");

        assertThat(created.nricHmac()).isEqualTo(nricProtection.hashOf("S1234567D", LEGAL_ENTITY_ID));
        assertThat(created.nricMasked()).isEqualTo("*****567D");
        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        String payload = new String(auditCaptor.getValue().changeData().ciphertext(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(payload).contains("{\"attribute\":\"nric\",\"before\":null,\"after\":\"*****567D\"}")
            .doesNotContain("1234567D").doesNotContain("1234567J");
    }

    @Test
    void aDuplicateNricInTheLegalEntityIsAConflictThatDoesNotEchoIt() {
        when(clients.existsByLegalEntityIdAndNricHmac(LEGAL_ENTITY_ID, nricProtection.hashOf("S1234567D", LEGAL_ENTITY_ID)))
            .thenReturn(true);

        assertThatThrownBy(() -> service.createClient(validCommand(), actor(), "req-nric-4"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessage("a client with this NRIC/FIN already exists in this legal entity");
        verify(clients, never()).saveAndFlush(any(Client.class));
    }

    @Test
    void anUpdateWithoutNricKeepsTheRecordedOne() {
        UUID clientId = UUID.randomUUID();
        Client client = clientWithNric(clientId, "S1234567D");
        String hmac = client.nricHmac();
        stubOwned(clientId, client);

        Client updated = service.updateClient(update(clientId, "21 Marina Boulevard", null), actor(), "req-nric-5");

        assertThat(updated.nricHmac()).isEqualTo(hmac);
        assertThat(updated.nricMasked()).isEqualTo("*****567D");
    }

    @Test
    void aNewNricReplacesTheOldResetsVerificationAndAuditsBothMasked() {
        UUID clientId = UUID.randomUUID();
        Client client = clientWithNric(clientId, "S1234567D");
        client.verify("reviewer", NOW);
        stubOwned(clientId, client);

        Client updated = service.updateClient(update(clientId, "10 Marina Boulevard", "T1234567J"), actor(), "req-nric-6");

        assertThat(updated.nricHmac()).isEqualTo(nricProtection.hashOf("T1234567J", LEGAL_ENTITY_ID));
        assertThat(updated.nricMasked()).isEqualTo("*****567J");
        assertThat(updated.verificationStatus()).isEqualTo(VerificationStatus.UNVERIFIED);
        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        String payload = new String(auditCaptor.getValue().changeData().ciphertext(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(payload).contains("{\"attribute\":\"nric\",\"before\":\"*****567D\",\"after\":\"*****567J\"}")
            .doesNotContain("1234567D").doesNotContain("1234567J");
    }

    @Test
    void theSameNricAgainIsNoChange() {
        UUID clientId = UUID.randomUUID();
        Client client = clientWithNric(clientId, "S1234567D");
        stubOwned(clientId, client);

        service.updateClient(update(clientId, "10 Marina Boulevard", "S 1234567 d"), actor(), "req-nric-7");

        verify(clients, never()).saveAndFlush(any(Client.class));
        verify(audits, never()).append(any());
    }

    @Test
    void anotherNumberWithTheSameLastFourIsStillAnAuditedChange() {
        UUID clientId = UUID.randomUUID();
        Client client = clientWithNric(clientId, "S1234567D");
        stubOwned(clientId, client);

        Client updated = service.updateClient(update(clientId, "10 Marina Boulevard", "S0024567D"), actor(), "req-nric-9");

        assertThat(updated.nricHmac()).isEqualTo(nricProtection.hashOf("S0024567D", LEGAL_ENTITY_ID));
        ArgumentCaptor<AuditEvent> auditCaptor = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(auditCaptor.capture());
        String payload = new String(auditCaptor.getValue().changeData().ciphertext(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(payload).contains("{\"attribute\":\"nric\",\"before\":\"*****567D\",\"after\":\"*****567D\"}");
    }

    @Test
    void anUpdateToAnotherClientsNricIsAConflict() {
        UUID clientId = UUID.randomUUID();
        stubOwned(clientId, clientWithNric(clientId, "S1234567D"));
        when(clients.existsByLegalEntityIdAndNricHmac(LEGAL_ENTITY_ID, nricProtection.hashOf("T1234567J", LEGAL_ENTITY_ID)))
            .thenReturn(true);

        assertThatThrownBy(() -> service.updateClient(update(clientId, "10 Marina Boulevard", "T1234567J"), actor(), "req-nric-8"))
            .isInstanceOf(DomainException.class)
            .hasMessage("a client with this NRIC/FIN already exists in this legal entity");
    }

    private CreateClientCommand withNric(String nric) {
        CreateClientCommand valid = validCommand();
        return new CreateClientCommand(valid.firstName(), valid.lastName(), valid.dateOfBirth(), valid.gender(),
            valid.email(), valid.phoneNumber(), valid.address(), valid.city(), valid.state(), valid.country(),
            valid.postalCode(), nric);
    }

    private Client clientWithNric(UUID clientId, String nric) {
        Client client = validClient(clientId);
        client.recordNric(nricProtection.protect(Nric.of(nric), LEGAL_ENTITY_ID, clientId));
        return client;
    }

    private void stubOwned(UUID clientId, Client client) {
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(
            LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), clientId, ClientLifecycle.DELETED)).thenReturn(Optional.of(client));
    }

    private UpdateClientCommand update(UUID clientId, String address, String nric) {
        return new UpdateClientCommand(clientId, 0L, "Jane", "Tan", LocalDate.of(1990, 1, 15), "Female",
            "jane.tan@example.com", "+6581234567", address, "Singapore", "Singapore", "Singapore", "018983", nric);
    }
}
