package com.scrooge.crm.engagementoutreach.domain.erasure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.engagementoutreach.domain.attempt.ClientLockPort;
import com.scrooge.crm.engagementoutreach.domain.erasure.ClientErasurePort.Erased;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** Which erasures this deployment applies, and that each runs under the client's write lock. */
class ClientErasureServiceTest {

    private static final UUID CLIENT = UUID.fromString("6f1c1f9e-0d7f-4c55-8a51-0f2b8f1f3c11");

    private final ClientLockPort locks = mock(ClientLockPort.class);
    private final ClientErasurePort rows = mock(ClientErasurePort.class);
    private final TransactionTemplate transaction = mock(TransactionTemplate.class);
    private final ClientErasureService service = new ClientErasureService(locks, rows, () -> "sg", transaction);

    private static ClientErasure erasure(String legalEntityId) {
        return new ClientErasure(UUID.randomUUID(), CLIENT, legalEntityId, Instant.parse("2026-11-03T02:00:00Z"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void erasesTheServedEntityUnderTheClientLock() {
        when(transaction.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>) call.getArgument(0))
                .doInTransaction(null));
        when(rows.erase(CLIENT, "sg")).thenReturn(new Erased(3, 2, 1));

        ClientErasureService.Outcome outcome = service.erase(erasure("sg"));

        assertThat(outcome).isEqualTo(new ClientErasureService.Outcome(true, new Erased(3, 2, 1)));
        InOrder order = inOrder(locks, rows);
        order.verify(locks).lockForWrite(CLIENT);
        order.verify(rows).erase(CLIENT, "sg");
    }

    @Test
    void anotherLegalEntityIsNotApplied() {
        ClientErasureService.Outcome outcome = service.erase(erasure("my"));

        assertThat(outcome.applied()).isFalse();
        assertThat(outcome.erased()).isEqualTo(Erased.NOTHING);
        verifyNoInteractions(transaction, locks, rows);
    }
}
