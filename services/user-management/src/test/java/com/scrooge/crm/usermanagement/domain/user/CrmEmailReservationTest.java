package com.scrooge.crm.usermanagement.domain.user;

import com.scrooge.crm.usermanagement.domain.*;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CrmEmailReservationTest {

    @Test
    void onlyTheRequestThatClaimedAPendingAddressCanReleaseIt() {
        UUID owner = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        CrmEmailReservation reservation = CrmEmailReservation.pending(
                "New.Address@bank.com", owner, request, Instant.parse("2026-09-15T12:00:00Z"));

        assertThat(reservation.emailNormalized()).isEqualTo("new.address@bank.com");
        assertThat(reservation.isPendingFor(request)).isTrue();
        assertThat(reservation.releasePending(UUID.randomUUID())).isFalse();
        assertThat(reservation.releasePending(request)).isTrue();
        assertThat(reservation.pendingRequestId()).isNull();
    }
}
