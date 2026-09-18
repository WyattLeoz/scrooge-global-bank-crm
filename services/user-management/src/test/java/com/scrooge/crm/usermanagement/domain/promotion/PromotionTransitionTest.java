package com.scrooge.crm.usermanagement.domain.promotion;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PromotionTransitionTest {

    private static final Instant NOW = Instant.parse("2026-09-16T08:00:00Z");

    @Test
    void recordsTheClientAssignmentBlockWithoutChangingTheAgentRole() {
        UUID transitionId = UUID.randomUUID();
        PromotionTransition transition = PromotionTransition.start(transitionId, "promotion-1", UUID.randomUUID(),
                UUID.randomUUID(), NOW);

        transition.recordBlock(true, 2, NOW.plusSeconds(1));

        assertThat(transition.id()).isEqualTo(transitionId);
        assertThat(transition.status()).isEqualTo(PromotionTransitionStatus.BLOCKED);
        assertThat(transition.remainingAssignmentCount()).isEqualTo(2);
        assertThat(transition.completedAt()).isNull();
    }

    @Test
    void completesOnlyAfterAnActiveZeroAssignmentBlockAndCannotBeCancelledAfterwards() {
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-2", UUID.randomUUID(),
                UUID.randomUUID(), NOW);

        transition.recordBlock(true, 0, NOW.plusSeconds(1));
        transition.complete(NOW.plusSeconds(2));

        assertThat(transition.status()).isEqualTo(PromotionTransitionStatus.COMPLETED);
        assertThat(transition.completedAt()).isEqualTo(NOW.plusSeconds(2));
        assertThatThrownBy(() -> transition.cancel(NOW.plusSeconds(3)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectsNegativeCountsAndCompletionWithoutAReadyBlock() {
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-3", UUID.randomUUID(),
                UUID.randomUUID(), NOW);

        assertThatThrownBy(() -> transition.recordBlock(true, -1, NOW)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> transition.complete(NOW)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cancelledTransitionsAreTerminal() {
        PromotionTransition transition = PromotionTransition.start(UUID.randomUUID(), "promotion-4", UUID.randomUUID(),
                UUID.randomUUID(), NOW);

        transition.cancel(NOW.plusSeconds(1));

        assertThatThrownBy(() -> transition.recordBlock(true, 0, NOW.plusSeconds(2)))
                .isInstanceOf(IllegalStateException.class);
    }
}
