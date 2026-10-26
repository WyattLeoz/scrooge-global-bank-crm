package com.scrooge.crm.clientmanagement.domain.client;

import static org.assertj.core.api.Assertions.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClientReassignmentTest {
    private final UUID source = UUID.randomUUID();
    private final UUID target = UUID.randomUUID();

    @Test void emptySelectionNeverAccidentallyTransfersEveryone() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ClientReassignment(source, target, List.of(), false));
        assertThat(new ClientReassignment(source, target, List.of(), true).allClients()).isTrue();
    }

    @Test void refusesAmbiguousDuplicateAndSelfTransfers() {
        UUID id = UUID.randomUUID();
        assertThatIllegalArgumentException().isThrownBy(() -> new ClientReassignment(source, source, List.of(id), false));
        assertThatIllegalArgumentException().isThrownBy(() -> new ClientReassignment(source, target, List.of(id, id), false));
        assertThatIllegalArgumentException().isThrownBy(() -> new ClientReassignment(source, target, List.of(id), true));
    }

    @Test void reorderedSelectionHasTheSameReplayFingerprint() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertThat(new ClientReassignment(source, target, List.of(a, b), false))
                .isEqualTo(new ClientReassignment(source, target, List.of(b, a), false));
    }
}
