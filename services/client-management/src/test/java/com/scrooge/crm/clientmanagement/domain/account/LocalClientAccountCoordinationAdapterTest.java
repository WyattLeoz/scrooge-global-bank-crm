package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.account.LocalClientAccountCoordinationAdapter;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditOutcome;
import com.scrooge.crm.clientmanagement.domain.audit.AuthorizationAuditRecorder;
import com.scrooge.crm.clientmanagement.domain.client.Client;
import com.scrooge.crm.clientmanagement.domain.client.ClientId;
import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycleReservation;
import com.scrooge.crm.clientmanagement.domain.client.ClientProfile;
import com.scrooge.crm.clientmanagement.domain.client.ClientRepository;
import com.scrooge.crm.clientmanagement.domain.client.ClientReservationService;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.Gender;
import com.scrooge.crm.clientmanagement.domain.client.PersonName;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.security.ClientAccessAction;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LocalClientAccountCoordinationAdapterTest {

    private static final Instant NOW = Instant.parse("2026-10-08T08:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";

    private final ClientRepository clients = mock(ClientRepository.class);
    private final ClientReservationService reservations = mock(ClientReservationService.class);
    private final AuthorizationAuditRecorder auditRecorder = mock(AuthorizationAuditRecorder.class);
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final LocalClientAccountCoordinationAdapter adapter =
        new LocalClientAccountCoordinationAdapter(clients, reservations, auditRecorder, clock);

    private final UUID clientId = UUID.randomUUID();
    private final String actorId = UUID.randomUUID().toString();

    @BeforeEach
    void defaultReservation() {
        when(reservations.acquireReservation(any(), any(), any(), any(Integer.class), any()))
            .thenReturn(new ClientLifecycleReservation(UUID.randomUUID(), clientId, ENTITY, actorId, "op", 30, NOW));
    }

    @Test
    void eligibleActiveApprovedClientIsEligible() {
        when(clients.findByClientId(clientId)).thenReturn(Optional.of(client("ACTIVE", "APPROVED")));

        var decision = adapter.checkEligibility(clientId, actorId, ENTITY, "corr");

        assertThat(decision.eligible()).isTrue();
        assertThat(decision.reason()).isNull();
    }

    @Test
    void localEligibilityPreservesFrozenReasonVocabulary() {
        assertReason(Optional.empty(), "CLIENT_NOT_FOUND");
        assertReason(Optional.of(client("ACTIVE", "APPROVED", "OTHER-ENTITY", actorId)), "ENTITY_MISMATCH");
        assertReason(Optional.of(client("ACTIVE", "APPROVED", ENTITY, UUID.randomUUID().toString())), "OWNERSHIP_MISMATCH");
        assertReason(Optional.of(client("DELETED", "APPROVED")), "CLIENT_DELETED");
        assertReason(Optional.of(client("INACTIVE", "UNVERIFIED")), "CLIENT_INACTIVE");
    }

    @Test
    void ineligibleAccountCreationRecordsDeniedAuthorizationIntent() {
        when(clients.findByClientId(clientId)).thenReturn(Optional.empty());

        var decision = adapter.checkEligibility(clientId, actorId, ENTITY, "create-denied");

        assertThat(decision.eligible()).isFalse();
        verify(auditRecorder).record(
            actorId,
            "create-denied",
            AuthorizationAuditOutcome.DENIED,
            "CLIENT_NOT_FOUND"
        );
    }

    @Test
    void acquireReservationDelegatesToLocalReservationService() {
        var reservation = adapter.acquireReservation(clientId, actorId, ENTITY, "op", "corr");

        assertThat(reservation.reservationId()).isNotNull();
        assertThat(reservation.status()).isEqualTo("ACQUIRED");
    }

    @Test
    void authorizeRejectsClientsTheActorDoesNotOwn() {
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(eq(ENTITY), eq(actorId), eq(clientId), any()))
            .thenReturn(Optional.empty());

        // Account authorization denies with the frozen Account problem vocabulary so an
        // inaccessible client is indistinguishable from an absent account.
        assertThatThrownBy(() -> adapter.authorize(clientId, actorId, ENTITY, ClientAccessAction.READ_ACCOUNTS, "corr"))
            .isInstanceOf(DomainException.class)
            .hasFieldOrPropertyWithValue("kind", DomainException.Kind.RESOURCE_NOT_FOUND).hasMessage("Client is unavailable");
        verify(auditRecorder).record(actorId, "corr", AuthorizationAuditOutcome.DENIED, "CLIENT_UNAVAILABLE");
    }

    @Test
    void authorizeAllowsOwnedActiveClient() {
        when(clients.findByLegalEntityIdAndOwningAgentIdAndClientIdAndLifecycleNot(eq(ENTITY), eq(actorId), eq(clientId), any()))
            .thenReturn(Optional.of(client("ACTIVE", "APPROVED")));

        adapter.authorize(clientId, actorId, ENTITY, ClientAccessAction.READ_ACCOUNTS, "corr");
    }

    private void assertReason(Optional<Client> result, String expectedReason) {
        when(clients.findByClientId(clientId)).thenReturn(result);
        var decision = adapter.checkEligibility(clientId, actorId, ENTITY, "corr");
        assertThat(decision.eligible()).isFalse();
        assertThat(decision.reason()).isEqualTo(expectedReason);
    }

    private Client client(String lifecycle, String verificationStatus) {
        return client(lifecycle, verificationStatus, ENTITY, actorId);
    }

    private Client client(String lifecycle, String verificationStatus, String entity, String owner) {
        ClientProfile profile = new ClientProfile(
            new PersonName("Jane"),
            new PersonName("Tan"),
            LocalDate.of(1990, 1, 15),
            Gender.FEMALE,
            new EmailAddress("jane.tan." + UUID.randomUUID() + "@example.com"),
            new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Boulevard", "Singapore", "Singapore", "Singapore", "018983")
        );
        Client client = Client.create(new ClientId(clientId), entity, owner, profile, NOW);
        if ("APPROVED".equals(verificationStatus)) {
            client.verify(owner, NOW);
        }
        if ("DELETED".equals(lifecycle)) {
            client.softDelete(NOW);
        }
        return client;
    }
}
