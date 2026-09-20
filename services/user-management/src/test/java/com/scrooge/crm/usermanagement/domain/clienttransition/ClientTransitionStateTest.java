package com.scrooge.crm.usermanagement.domain.clienttransition;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ClientTransitionStateTest {

    @Test
    void onlyAnActiveZeroAssignmentBlockIsReadyForPromotion() {
        assertThat(new ClientTransitionState(true, 0).readyForPromotion()).isTrue();
        assertThat(new ClientTransitionState(true, 1).readyForPromotion()).isFalse();
        assertThat(new ClientTransitionState(false, 0).readyForPromotion()).isFalse();
    }

    @Test
    void refusesANegativeAssignmentCount() {
        assertThatThrownBy(() -> new ClientTransitionState(true, -1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
