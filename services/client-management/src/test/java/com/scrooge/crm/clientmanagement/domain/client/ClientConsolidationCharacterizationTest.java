package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.account.ActiveAccountQuery;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAccessPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutcome;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientEligibilityDecision;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycle;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfilePolicy;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.ClientReservationService;
import com.scrooge.crm.clientmanagement.domain.client.ClientService;
import com.scrooge.crm.clientmanagement.domain.client.CreateClientCommand;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.RegionPolicy;
import com.scrooge.crm.clientmanagement.domain.client.SingaporeRegionPolicy;
import com.scrooge.crm.clientmanagement.domain.client.VerificationStatus;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEvent;
import com.scrooge.crm.clientmanagement.domain.notification.EmailEventType;
import com.scrooge.crm.clientmanagement.domain.notification.NotificationOutboxPort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.nio.charset.StandardCharsets;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Phase 0 characterization of Client Management behaviour that the Account consolidation depends
 * on: the internal client-eligibility reason contract that Account Management consumes, and the
 * atomic audit/notification intent created with a client.
 *
 * <p>Docker-free; runs under Surefire. Persistence-level atomicity is additionally characterized
 * by the Docker-dependent {@code AtomicOutboxPersistenceIT}, which is pending while Docker is
 * unavailable.
 */
class ClientConsolidationCharacterizationTest {

    private static final Instant NOW = Instant.parse("2026-09-18T10:00:00Z");
    private static final ZoneId SG_ZONE = ZoneId.of("Asia/Singapore");
    private static final UUID AGENT_USER_ID = UUID.fromString("8d6648bb-8a15-4b44-9a82-ca5f8d34beb1");
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");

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

    private final ClientService service = new ClientService(clients, audits, notifications, encryption, profilePolicy,
        regionPolicy, authorization, reservationService, activeAccountQuery, auditAccess, clock, SG_ZONE, mock(com.scrooge.crm.clientmanagement.domain.promotion.AssignmentGuardPort.class),
        new FakeNricProtection(), com.scrooge.crm.clientmanagement.domain.shared.ReplicaReads.direct());

    @BeforeEach
    void encryptIdentity() {
        when(encryption.encrypt(any(byte[].class))).thenAnswer(invocation ->
            new EncryptedPayload("test-key", invocation.getArgument(0)));
        when(encryption.encrypt(any(String.class))).thenAnswer(invocation ->
            new EncryptedPayload("test-key", invocation.getArgument(0).toString().getBytes(StandardCharsets.UTF_8)));
        when(clients.saveAndFlush(any(Client.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void clientCreationWritesOneCreateAuditIntentAndOneNotificationIntent() {
        service.createClient(validCommand(), actor(), "corr-create");

        ArgumentCaptor<AuditEvent> audit = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo(AuditAction.CREATE);
        assertThat(audit.getValue().outcome()).isEqualTo(AuditOutcome.SUCCESS);
        assertThat(audit.getValue().correlationId()).isEqualTo("corr-create");

        ArgumentCaptor<EmailEvent> email = ArgumentCaptor.forClass(EmailEvent.class);
        verify(notifications).append(email.capture());
        assertThat(email.getValue().eventType()).isEqualTo(EmailEventType.CLIENT_CREATED);
        assertThat(email.getValue().recipients()).hasSize(1);
    }

    @Test
    void eligibilityReportsDistinctReasonCodesForEachDenialCause() {
        // Not found
        when(clients.findByClientId(CLIENT_ID)).thenReturn(Optional.empty());
        assertThat(service.checkEligibility(CLIENT_ID, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID).reason())
            .isEqualTo("CLIENT_NOT_FOUND");

        // Cross-legal-entity access is denied without leaking lifecycle.
        Client foreign = client("HK-TEST-ENTITY", AGENT_USER_ID.toString(), ClientLifecycle.ACTIVE,
            VerificationStatus.APPROVED);
        when(clients.findByClientId(CLIENT_ID)).thenReturn(Optional.of(foreign));
        ClientEligibilityDecision entityMismatch =
            service.checkEligibility(CLIENT_ID, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);
        assertThat(entityMismatch.reason()).isEqualTo("ENTITY_MISMATCH");
        assertThat(entityMismatch.lifecycle()).isNull();

        // Cross-agent access is denied without leaking lifecycle.
        Client foreignOwner = client(LEGAL_ENTITY_ID, UUID.randomUUID().toString(), ClientLifecycle.ACTIVE,
            VerificationStatus.APPROVED);
        when(clients.findByClientId(CLIENT_ID)).thenReturn(Optional.of(foreignOwner));
        ClientEligibilityDecision ownershipMismatch =
            service.checkEligibility(CLIENT_ID, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);
        assertThat(ownershipMismatch.reason()).isEqualTo("OWNERSHIP_MISMATCH");
        assertThat(ownershipMismatch.lifecycle()).isNull();

        // Deleted, then unverified, then eligible.
        when(clients.findByClientId(CLIENT_ID)).thenReturn(Optional.of(
            client(LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), ClientLifecycle.DELETED, VerificationStatus.APPROVED)));
        assertThat(service.checkEligibility(CLIENT_ID, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID).reason())
            .isEqualTo("CLIENT_DELETED");

        // Inactive takes precedence over verification status.
        when(clients.findByClientId(CLIENT_ID)).thenReturn(Optional.of(
            client(LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), ClientLifecycle.INACTIVE, VerificationStatus.UNVERIFIED)));
        assertThat(service.checkEligibility(CLIENT_ID, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID).reason())
            .isEqualTo("CLIENT_INACTIVE");

        when(clients.findByClientId(CLIENT_ID)).thenReturn(Optional.of(
            client(LEGAL_ENTITY_ID, AGENT_USER_ID.toString(), ClientLifecycle.ACTIVE, VerificationStatus.APPROVED)));
        ClientEligibilityDecision eligible =
            service.checkEligibility(CLIENT_ID, AGENT_USER_ID.toString(), LEGAL_ENTITY_ID);
        assertThat(eligible.eligible()).isTrue();
        assertThat(eligible.reason()).isNull();
        assertThat(eligible.lifecycle()).isEqualTo("ACTIVE");
        assertThat(eligible.verificationStatus()).isEqualTo("APPROVED");
    }

    private Client client(String legalEntityId, String owningAgentId, ClientLifecycle lifecycle,
            VerificationStatus verification) {
        Client client = Client.create(new ClientId(CLIENT_ID), legalEntityId, owningAgentId, profile(), NOW);
        if (verification == VerificationStatus.APPROVED) {
            client.verify(owningAgentId, NOW);
        }
        if (lifecycle == ClientLifecycle.DELETED) {
            client.softDelete(NOW);
        }
        return client;
    }

    private ClientProfile profile() {
        return new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane.tan@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
    }

    private CreateClientCommand validCommand() {
        return new CreateClientCommand("Jane", "Tan", LocalDate.of(1990, 1, 15), "Female", "jane.tan@example.com",
            "+6581234567", "10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983", "S1234567D");
    }

    private Actor actor() {
        return new Actor("agent-cognito-sub", "refresh-family-1", NOW.minusSeconds(60), "frontend-client",
            Set.of("client-management/clients/write"), AGENT_USER_ID, LEGAL_ENTITY_ID);
    }
}
