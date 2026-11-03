package com.scrooge.crm.clientmanagement.domain.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientmanagement.domain.account.ActiveAccountQuery;
import com.scrooge.crm.clientmanagement.domain.audit.AuditAction;
import com.scrooge.crm.clientmanagement.domain.audit.AuditEvent;
import com.scrooge.crm.clientmanagement.domain.audit.AuditOutboxPort;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutbox;
import com.scrooge.crm.clientmanagement.domain.notification.BusinessEventOutboxRepository;
import com.scrooge.crm.clientmanagement.domain.onboarding.OnboardingStoragePort;
import com.scrooge.crm.clientmanagement.domain.security.Actor;
import com.scrooge.crm.clientmanagement.domain.security.ClientOperationAuthorizationService;
import com.scrooge.crm.clientmanagement.domain.security.UserRole;
import com.scrooge.crm.clientmanagement.domain.shared.DependencyUnavailableException;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import com.scrooge.crm.clientmanagement.domain.shared.EncryptedPayload;
import com.scrooge.crm.clientmanagement.domain.shared.PayloadEncryptionPort;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ClientErasureServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-03T02:00:00Z");
    private static final String ENTITY = "sg";
    private static final UUID ADMIN_ID = UUID.fromString("c3a1d7e2-61f4-4c9b-8e0d-2b6f5a7c8e90");

    private final ClientRepository clients = mock(ClientRepository.class);
    private final ClientErasureStorePort store = mock(ClientErasureStorePort.class);
    private final OnboardingStoragePort storage = mock(OnboardingStoragePort.class);
    private final AuditOutboxPort audits = mock(AuditOutboxPort.class);
    private final BusinessEventOutboxRepository events = mock(BusinessEventOutboxRepository.class);
    private final PayloadEncryptionPort encryption = mock(PayloadEncryptionPort.class);
    private final ClientOperationAuthorizationService authorization = mock(ClientOperationAuthorizationService.class);
    private final ClientReservationService reservations = mock(ClientReservationService.class);
    private final ActiveAccountQuery accounts = mock(ActiveAccountQuery.class);

    private final ClientErasureService service = new ClientErasureService(clients, store, storage, audits, events,
        encryption, authorization, reservations, accounts, Clock.fixed(NOW, ZoneOffset.UTC));

    private Client client;

    @BeforeEach
    void setUp() {
        client = Client.create(ClientId.generate(), ENTITY, UUID.randomUUID().toString(), new ClientProfile(
            new PersonName("Jane"), new PersonName("Tan"), LocalDate.of(1990, 1, 15), Gender.FEMALE,
            new EmailAddress("jane.tan@example.com"), new PhoneNumber("+6581234567"),
            new PostalAddress("10 Marina Blvd", "Singapore", "Singapore", "Singapore", "018983")), NOW.minusSeconds(86_400));
        client.recordNric(new FakeNricProtection().protect(Nric.of("S1234567D"), ENTITY, client.clientId().value()));
        when(clients.findWithLockByLegalEntityIdAndClientId(ENTITY, client.clientId().value()))
            .thenReturn(Optional.of(client));
        when(clients.saveAndFlush(any(Client.class))).thenAnswer(call -> call.getArgument(0));
        when(encryption.encrypt(anyString())).thenAnswer(call ->
            new EncryptedPayload("k", call.<String>getArgument(0).getBytes(StandardCharsets.UTF_8)));
        when(store.eraseRecords(anyString(), any(), any(), any()))
            .thenReturn(new ClientErasureStorePort.ErasedRecords(1, 0, 1, 1, 3, 2, 0));
        when(authorization.reauthorizeErasure(any(), anyString())).thenAnswer(call -> {
            Actor actor = call.getArgument(0);
            if (!actor.isAdministrator()) {
                throw new ClientForbiddenException();
            }
            return actor;
        });
    }

    @Test
    void anAdminErasesTheClientOnceWithIdsOnlyRecords() {
        var result = service.erase(client.clientId().value(), actor(UserRole.ADMIN), "corr");

        assertThat(result.alreadyErased()).isFalse();
        assertThat(result.erasedAt()).isEqualTo(NOW);
        assertThat(client.firstName()).isEqualTo("Erased");
        assertThat(client.emailNormalized()).isEqualTo("erased-" + client.clientId().value() + "@erased.invalid");
        assertThat(client.phoneCanonical()).matches("^\\+00[0-9]{13}$");
        assertThat(client.hasNric()).isFalse();
        assertThat(client.nricLast4()).isNull();
        assertThat(client.lifecycle()).isEqualTo(ClientLifecycle.DELETED);
        assertThat(client.deletedAt()).isEqualTo(NOW);
        verify(storage).deleteAll("onboarding/" + client.clientId().value() + "/");

        ArgumentCaptor<AuditEvent> audit = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audits).append(audit.capture());
        assertThat(audit.getValue().action()).isEqualTo(AuditAction.ERASE);
        assertThat(audit.getValue().actorId()).isEqualTo(ADMIN_ID.toString());
        assertThat(new String(audit.getValue().changeData().ciphertext(), StandardCharsets.UTF_8))
            .isEqualTo("{\"clientId\":\"" + client.clientId().value() + "\"}");
        ArgumentCaptor<BusinessEventOutbox> event = ArgumentCaptor.forClass(BusinessEventOutbox.class);
        verify(events).save(event.capture());
        assertThat(event.getValue().eventType()).isEqualTo("client.erased");
        assertThat(event.getValue().deduplicationKey()).isEqualTo("client-erased:" + client.clientId().value());
        assertThat(event.getValue().payload()).contains(client.clientId().value().toString(), "\"legalEntityId\":\"sg\"")
            .doesNotContain("jane", "Tan", "Marina", "8123");
    }

    @Test
    void erasingAnErasedClientChangesNothing() {
        client.erase(NOW.minusSeconds(60));

        var result = service.erase(client.clientId().value(), actor(UserRole.ADMIN), "corr");

        assertThat(result.alreadyErased()).isTrue();
        assertThat(result.erasedAt()).isEqualTo(NOW.minusSeconds(60));
        verifyNoInteractions(store, storage, audits, events);
        verify(clients, never()).saveAndFlush(any());
    }

    @Test
    void anAgentMayNotErase() {
        assertThatThrownBy(() -> service.erase(client.clientId().value(), actor(UserRole.AGENT), "corr"))
            .isInstanceOf(ClientForbiddenException.class);
        verifyNoInteractions(store, storage, audits, events);
    }

    @Test
    void aClientWithOpenAccountsIsRefused() {
        when(accounts.hasActiveAccounts(client.clientId().value())).thenReturn(true);

        assertThatThrownBy(() -> service.erase(client.clientId().value(), actor(UserRole.ADMIN), "corr"))
            .isInstanceOf(DomainException.class).hasMessageContaining("open accounts");
        assertThat(client.isErased()).isFalse();
        verifyNoInteractions(store, storage, audits, events);
    }

    @Test
    void storageFailureErasesNothingAndIsADependencyFailure() {
        doThrow(new IllegalStateException("s3 down")).when(storage).deleteAll(anyString());

        assertThatThrownBy(() -> service.erase(client.clientId().value(), actor(UserRole.ADMIN), "corr"))
            .isInstanceOf(DependencyUnavailableException.class);
        assertThat(client.isErased()).isFalse();
        verifyNoInteractions(store, audits, events);
    }

    @Test
    void aSoftDeletedClientKeepsItsDeletionTime() {
        client.softDelete(NOW.minusSeconds(3_600));

        service.erase(client.clientId().value(), actor(UserRole.ADMIN), "corr");

        assertThat(client.deletedAt()).isEqualTo(NOW.minusSeconds(3_600));
        assertThat(client.erasedAt()).isEqualTo(NOW);
        verify(store).eraseRecords(eq(ENTITY), eq(client.clientId().value()), any(), any());
    }

    @Test
    void placeholderPhonesStayInTheirOwnRange() {
        assertThat(Client.erasedPhone(UUID.fromString("00000000-0000-0000-0000-000000000000"))).isEqualTo("+000000000000000");
        assertThat(Client.erasedPhone(UUID.randomUUID())).matches("^\\+00[0-9]{13}$");
    }

    private static Actor actor(UserRole role) {
        return new Actor("sub", "jti", NOW.minusSeconds(60), "frontend-client",
            Set.of("client-management/clients.write"), ADMIN_ID, ENTITY, role);
    }
}
