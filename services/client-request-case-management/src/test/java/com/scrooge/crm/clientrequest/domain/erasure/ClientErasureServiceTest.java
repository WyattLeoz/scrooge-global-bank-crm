package com.scrooge.crm.clientrequest.domain.erasure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.AuditOutbox;
import com.scrooge.crm.clientrequest.domain.AuditOutboxRepository;
import com.scrooge.crm.clientrequest.domain.documents.DocumentPipelinePort;
import com.scrooge.crm.clientrequest.domain.notetaker.NotetakerService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

class ClientErasureServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-03T02:00:00Z");
    private static final UUID CLIENT = UUID.fromString("6f1d2c3b-4a59-4e6f-8a7b-9c0d1e2f3a4b");
    private static final ClientErasureRequest REQUEST = new ClientErasureRequest(UUID.randomUUID(), CLIENT, "sg", NOW.minusSeconds(2));

    private final ClientErasureStore store = mock(ClientErasureStore.class);
    private final DocumentPipelinePort documents = mock(DocumentPipelinePort.class);
    private final NotetakerService notetakers = mock(NotetakerService.class);
    private final AuditOutboxRepository audits = mock(AuditOutboxRepository.class);
    private final ClientErasureService service = new ClientErasureService(store, documents, notetakers, audits,
        TransactionOperations.withoutTransaction(), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void theClientsFilesAreDeletedAfterTheirDataIsBlankedAndTheErasureIsAuditedWithTheirIdOnly() {
        String key = "cases/" + UUID.randomUUID() + "/" + UUID.randomUUID();
        when(store.erase(CLIENT.toString(), NOW)).thenReturn(new ClientErasureStore.Erased(2, 14, List.of(key)));
        when(documents.isEnabled()).thenReturn(true);
        when(notetakers.forgetClient(CLIENT.toString())).thenReturn(1);

        ClientErasureService.Result result = service.erase(REQUEST);

        assertThat(result).isEqualTo(new ClientErasureService.Result(2, 14, 1, 1));
        var order = inOrder(notetakers, store, documents);
        order.verify(notetakers).forgetClient(CLIENT.toString());
        order.verify(store).erase(CLIENT.toString(), NOW);
        order.verify(documents).delete(key);
        ArgumentCaptor<AuditOutbox> audited = ArgumentCaptor.forClass(AuditOutbox.class);
        verify(audits).save(audited.capture());
        assertThat(audited.getValue().action()).isEqualTo("CASE_CLIENT_DATA_ERASED");
        assertThat(audited.getValue().clientId()).isEqualTo(CLIENT.toString());
        assertThat(audited.getValue().caseId()).isNull();
        assertThat(audited.getValue().actorId()).isEqualTo("system");
        assertThat(audited.getValue().idempotencyKey()).isEqualTo("client-erasure:" + CLIENT);
    }

    @Test
    void aSecondDeliveryIsNotAuditedAgainButStillAsksForTheFilesToBeDeleted() {
        String key = "cases/c/a";
        when(store.erase(CLIENT.toString(), NOW)).thenReturn(new ClientErasureStore.Erased(2, 0, List.of(key)));
        when(documents.isEnabled()).thenReturn(true);
        when(audits.existsByIdempotencyKey("client-erasure:" + CLIENT)).thenReturn(true);

        assertThat(service.erase(REQUEST).changedRows()).isZero();

        verify(audits, never()).save(any());
        verify(documents).delete(key);
    }

    @Test
    void aFileThatCannotBeDeletedFailsTheErasureSoTheEventIsDeliveredAgain() {
        when(store.erase(CLIENT.toString(), NOW)).thenReturn(new ClientErasureStore.Erased(1, 5, List.of("cases/c/a")));
        when(documents.isEnabled()).thenReturn(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("S3 unavailable")).when(documents).delete("cases/c/a");

        assertThatThrownBy(() -> service.erase(REQUEST)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void storedFilesWithNoBucketToDeleteThemFromFailTheErasure() {
        when(store.erase(CLIENT.toString(), NOW)).thenReturn(new ClientErasureStore.Erased(1, 5, List.of("cases/c/a")));
        when(documents.isEnabled()).thenReturn(false);

        assertThatThrownBy(() -> service.erase(REQUEST)).isInstanceOf(IllegalStateException.class);
        verify(documents, never()).delete(any());
    }

    @Test
    void withNoFilesTheBucketIsNotNeededAndOnlyKeysUnderCasesAreDeleted() {
        when(store.erase(CLIENT.toString(), NOW)).thenReturn(new ClientErasureStore.Erased(0, 0, List.of()));

        assertThat(service.erase(REQUEST).filesDeleted()).isZero();
        verify(documents, never()).delete(any());

        when(store.erase(CLIENT.toString(), NOW)).thenReturn(new ClientErasureStore.Erased(1, 1, List.of("onboarding/x", "cases/c/a")));
        when(documents.isEnabled()).thenReturn(true);
        assertThat(service.erase(REQUEST).filesDeleted()).isEqualTo(1);
        verify(documents, never()).delete("onboarding/x");
        verify(documents).delete("cases/c/a");
    }

    @Test
    void aNotetakerThatCannotBeReachedDoesNotStopTheErasure() {
        when(notetakers.forgetClient(CLIENT.toString())).thenThrow(new IllegalStateException("notetaker down"));
        when(store.erase(CLIENT.toString(), NOW)).thenReturn(new ClientErasureStore.Erased(1, 3, List.of()));

        assertThat(service.erase(REQUEST)).isEqualTo(new ClientErasureService.Result(1, 3, 0, 0));
    }
}
