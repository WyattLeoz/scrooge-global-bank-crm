package com.scrooge.crm.clientmanagement.domain.importing;

import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpoint;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointRepository;
import com.scrooge.crm.clientmanagement.domain.importing.ImportCheckpointStore;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The per-source checkpoint store returns a row-locked checkpoint so only one run can advance a
 * source cursor at a time; it creates the row on first use.
 */
class ImportCheckpointStoreTest {

    private static final Instant NOW = Instant.parse("2026-10-11T08:00:00Z");
    private static final String ENTITY = "SG-TEST-ENTITY";
    private static final String SOURCE = "CORE-BANK";

    private final ImportCheckpointRepository repository = mock(ImportCheckpointRepository.class);
    private final ImportCheckpointStore store = new ImportCheckpointStore(repository,
        Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void createsTheCheckpointOnFirstUse() {
        when(repository.findWithLockBySourceSystemAndLegalEntityId(SOURCE, ENTITY)).thenReturn(Optional.empty());
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        ImportCheckpoint checkpoint = store.acquire(SOURCE, ENTITY);

        assertThat(checkpoint.sourceSystem()).isEqualTo(SOURCE);
        assertThat(checkpoint.legalEntityId()).isEqualTo(ENTITY);
        verify(repository).save(checkpoint);
    }

    @Test
    void returnsTheLockedExistingCheckpoint() {
        ImportCheckpoint existing = new ImportCheckpoint(SOURCE, ENTITY, NOW);
        when(repository.findWithLockBySourceSystemAndLegalEntityId(SOURCE, ENTITY))
            .thenReturn(Optional.of(existing));

        assertThat(store.acquire(SOURCE, ENTITY)).isSameAs(existing);
    }
}
