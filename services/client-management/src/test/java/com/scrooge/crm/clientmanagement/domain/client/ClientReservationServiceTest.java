package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycleReservation;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycleReservationRepository;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.ClientReservationService;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.ReservationStatus;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ClientReservationServiceTest {

    private static final Instant NOW = Instant.parse("2026-09-19T04:00:00Z");
    private static final UUID CLIENT_ID = UUID.fromString("f47ac10b-58cc-4372-a567-0e02b2c3d479");
    private static final UUID RESERVATION_ID = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final String AGENT_ID = "8d6648bb-8a15-4b44-9a82-ca5f8d34beb1";
    private static final String OTHER_AGENT_ID = "9e7759cc-9b26-5c55-ab93-db6e9e45cfc2";
    private static final String LEGAL_ENTITY_ID = "SG-TEST-ENTITY";
    private static final String IDEMPOTENCY_KEY = "idem-res-service-1";

    @Mock
    private ClientLifecycleReservationRepository reservationRepository;

    @Mock
    private ClientRepository clientRepository;

    private SimpleMeterRegistry meterRegistry;
    private Clock clock;
    private ClientReservationService service;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        service = new ClientReservationService(reservationRepository, clientRepository, clock, meterRegistry);
    }

    @Test
    void acquireReservation_success_createsNewReservation() {
        Client client = createActiveApprovedClient(CLIENT_ID, LEGAL_ENTITY_ID, AGENT_ID);
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, IDEMPOTENCY_KEY))
            .thenReturn(Optional.empty());
        when(clientRepository.findWithLockByClientId(CLIENT_ID))
            .thenReturn(Optional.of(client));
        when(reservationRepository.saveAndFlush(any(ClientLifecycleReservation.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        ClientLifecycleReservation result = service.acquireReservation(
            CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID, 30, IDEMPOTENCY_KEY
        );

        assertThat(result).isNotNull();
        assertThat(result.clientId()).isEqualTo(CLIENT_ID);
        assertThat(result.legalEntityId()).isEqualTo(LEGAL_ENTITY_ID);
        assertThat(result.requestingActorId()).isEqualTo(AGENT_ID);
        assertThat(result.idempotencyKey()).isEqualTo(IDEMPOTENCY_KEY);
        assertThat(result.status()).isEqualTo(ReservationStatus.ACQUIRED);
        assertThat(result.leaseDurationSeconds()).isEqualTo(30);
        assertThat(result.createdAt()).isEqualTo(NOW);
        assertThat(result.expiresAt()).isEqualTo(NOW.plusSeconds(30));
        verify(reservationRepository).saveAndFlush(any(ClientLifecycleReservation.class));
    }

    @Test
    void acquireReservation_idempotencyReplay_returnsExistingReservation() {
        ClientLifecycleReservation existing = new ClientLifecycleReservation(
            RESERVATION_ID,
            CLIENT_ID,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            IDEMPOTENCY_KEY,
            30,
            NOW
        );
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, IDEMPOTENCY_KEY))
            .thenReturn(Optional.of(existing));

        ClientLifecycleReservation result = service.acquireReservation(
            CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID, 30, IDEMPOTENCY_KEY
        );

        assertThat(result).isSameAs(existing);
        verify(reservationRepository, never()).saveAndFlush(any());
        verify(clientRepository, never()).findWithLockByClientId(any());
    }

    @Test
    void acquireReservation_clientNotFound_throwsConflict() {
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, IDEMPOTENCY_KEY))
            .thenReturn(Optional.empty());
        when(clientRepository.findWithLockByClientId(CLIENT_ID))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.acquireReservation(
            CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID, 30, IDEMPOTENCY_KEY
        )).isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("Client not found");
    }

    @Test
    void acquireReservation_ownershipMismatch_throwsConflict() {
        Client client = createActiveApprovedClient(CLIENT_ID, LEGAL_ENTITY_ID, OTHER_AGENT_ID);
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, IDEMPOTENCY_KEY))
            .thenReturn(Optional.empty());
        when(clientRepository.findWithLockByClientId(CLIENT_ID))
            .thenReturn(Optional.of(client));

        assertThatThrownBy(() -> service.acquireReservation(
            CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID, 30, IDEMPOTENCY_KEY
        )).isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("Client is not owned by requesting agent");
    }

    @Test
    void acquireReservation_entityMismatch_throwsConflict() {
        Client client = createActiveApprovedClient(CLIENT_ID, "OTHER-ENTITY", AGENT_ID);
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, IDEMPOTENCY_KEY))
            .thenReturn(Optional.empty());
        when(clientRepository.findWithLockByClientId(CLIENT_ID))
            .thenReturn(Optional.of(client));

        assertThatThrownBy(() -> service.acquireReservation(
            CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID, 30, IDEMPOTENCY_KEY
        )).isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("Client belongs to a different legal entity");
    }

    @Test
    void acquireReservation_clientUnverified_throwsConflict() {
        Client client = createRawClient(CLIENT_ID, LEGAL_ENTITY_ID, AGENT_ID); // Unverified, inactive
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, IDEMPOTENCY_KEY))
            .thenReturn(Optional.empty());
        when(clientRepository.findWithLockByClientId(CLIENT_ID))
            .thenReturn(Optional.of(client));

        assertThatThrownBy(() -> service.acquireReservation(
            CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID, 30, IDEMPOTENCY_KEY
        )).isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("Cannot acquire reservation on inactive client");
    }

    @Test
    void acquireReservation_clientDeleted_throwsConflict() {
        Client client = createActiveApprovedClient(CLIENT_ID, LEGAL_ENTITY_ID, AGENT_ID);
        client.softDelete(NOW);
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, IDEMPOTENCY_KEY))
            .thenReturn(Optional.empty());
        when(clientRepository.findWithLockByClientId(CLIENT_ID))
            .thenReturn(Optional.of(client));

        assertThatThrownBy(() -> service.acquireReservation(
            CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID, 30, IDEMPOTENCY_KEY
        )).isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("Cannot acquire reservation on soft-deleted client");
    }

    @Test
    void commitReservation_success_transitionsToCommitted() {
        ClientLifecycleReservation reservation = new ClientLifecycleReservation(
            RESERVATION_ID,
            CLIENT_ID,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            IDEMPOTENCY_KEY,
            30,
            NOW
        );
        when(reservationRepository.findByReservationId(RESERVATION_ID))
            .thenReturn(Optional.of(reservation));
        when(reservationRepository.saveAndFlush(reservation)).thenReturn(reservation);

        ClientLifecycleReservation result = service.commitReservation(RESERVATION_ID);

        assertThat(result.status()).isEqualTo(ReservationStatus.COMMITTED);
        assertThat(result.updatedAt()).isEqualTo(NOW);
        verify(reservationRepository).saveAndFlush(reservation);
    }

    @Test
    void commitReservation_notFound_throwsNotFound() {
        when(reservationRepository.findByReservationId(RESERVATION_ID))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.commitReservation(RESERVATION_ID))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CLIENT_NOT_FOUND);
    }

    @Test
    void commitReservation_afterLeaseExpiry_confirmsPersistedAccount() {
        // Created 40s ago with 30s lease -> already expired at NOW
        ClientLifecycleReservation reservation = new ClientLifecycleReservation(
            RESERVATION_ID,
            CLIENT_ID,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            IDEMPOTENCY_KEY,
            30,
            NOW.minusSeconds(40)
        );
        when(reservationRepository.findByReservationId(RESERVATION_ID))
            .thenReturn(Optional.of(reservation));

        when(reservationRepository.saveAndFlush(reservation)).thenReturn(reservation);

        ClientLifecycleReservation result = service.commitReservation(RESERVATION_ID);

        assertThat(result.status()).isEqualTo(ReservationStatus.COMMITTED);
        assertThat(result.updatedAt()).isEqualTo(NOW);
        verify(reservationRepository).saveAndFlush(reservation);
    }

    @Test
    void releaseReservation_success_transitionsToReleased() {
        ClientLifecycleReservation reservation = new ClientLifecycleReservation(
            RESERVATION_ID,
            CLIENT_ID,
            LEGAL_ENTITY_ID,
            AGENT_ID,
            IDEMPOTENCY_KEY,
            30,
            NOW
        );
        when(reservationRepository.findByReservationId(RESERVATION_ID))
            .thenReturn(Optional.of(reservation));
        when(reservationRepository.saveAndFlush(reservation)).thenReturn(reservation);

        ClientLifecycleReservation result = service.releaseReservation(RESERVATION_ID, "ABORTED_BY_USER");

        assertThat(result.status()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(result.releaseReason()).isEqualTo("ABORTED_BY_USER");
        assertThat(result.updatedAt()).isEqualTo(NOW);
        verify(reservationRepository).saveAndFlush(reservation);
    }

    @Test
    void releaseReservation_notFound_throwsNotFound() {
        when(reservationRepository.findByReservationId(RESERVATION_ID))
            .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.releaseReservation(RESERVATION_ID, "FAILED"))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CLIENT_NOT_FOUND);
    }

    @Test
    void hasActiveReservations_delegatesToRepository() {
        when(reservationRepository.existsByClientIdAndStatusAndExpiresAtAfter(CLIENT_ID, ReservationStatus.ACQUIRED, NOW))
            .thenReturn(true);

        boolean hasActive = service.hasActiveReservations(CLIENT_ID);
        assertThat(hasActive).isTrue();

        when(reservationRepository.existsByClientIdAndStatusAndExpiresAtAfter(CLIENT_ID, ReservationStatus.ACQUIRED, NOW))
            .thenReturn(false);

        boolean hasNone = service.hasActiveReservations(CLIENT_ID);
        assertThat(hasNone).isFalse();
    }

    @Test
    void metrics_trackReservationLifecycleCounters() {
        Client client = createActiveApprovedClient(CLIENT_ID, LEGAL_ENTITY_ID, AGENT_ID);
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, IDEMPOTENCY_KEY))
            .thenReturn(Optional.empty());
        when(clientRepository.findWithLockByClientId(CLIENT_ID))
            .thenReturn(Optional.of(client));
        when(reservationRepository.saveAndFlush(any(ClientLifecycleReservation.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));

        // 1. Acquire
        ClientLifecycleReservation acquired = service.acquireReservation(
            CLIENT_ID, AGENT_ID, LEGAL_ENTITY_ID, 30, IDEMPOTENCY_KEY
        );
        assertThat(meterRegistry.counter("crm.reservation.acquired").count()).isEqualTo(1.0);

        // 2. Commit
        when(reservationRepository.findByReservationId(acquired.reservationId()))
            .thenReturn(Optional.of(acquired));
        service.commitReservation(acquired.reservationId());
        assertThat(meterRegistry.counter("crm.reservation.committed").count()).isEqualTo(1.0);

        // 3. Release
        ClientLifecycleReservation acquiredForRelease = new ClientLifecycleReservation(
            UUID.randomUUID(), CLIENT_ID, LEGAL_ENTITY_ID, AGENT_ID, "idem-2", 30, NOW
        );
        when(reservationRepository.findByReservationId(acquiredForRelease.reservationId()))
            .thenReturn(Optional.of(acquiredForRelease));
        service.releaseReservation(acquiredForRelease.reservationId(), "test release");
        assertThat(meterRegistry.counter("crm.reservation.released").count()).isEqualTo(1.0);

        // 4. Conflict on missing client
        when(reservationRepository.findByLegalEntityIdAndIdempotencyKey(LEGAL_ENTITY_ID, "idem-conflict"))
            .thenReturn(Optional.empty());
        UUID unknownClientId = UUID.randomUUID();
        when(clientRepository.findWithLockByClientId(unknownClientId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.acquireReservation(
            unknownClientId, AGENT_ID, LEGAL_ENTITY_ID, 30, "idem-conflict"
        )).isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT);
        assertThat(meterRegistry.counter("crm.reservation.conflict").count()).isEqualTo(1.0);
    }

    private Client createActiveApprovedClient(UUID clientId, String legalEntityId, String owningAgentId) {
        Client client = createRawClient(clientId, legalEntityId, owningAgentId);
        client.verify(owningAgentId, NOW);
        return client;
    }

    private Client createRawClient(UUID clientId, String legalEntityId, String owningAgentId) {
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
}
