package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.client.ClientLifecycleReservation;
import com.scrooge.crm.clientmanagement.domain.client.ReservationStatus;
import com.scrooge.crm.clientmanagement.domain.shared.DomainException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientLifecycleReservationTest {

    private static final Instant CREATED_AT = Instant.parse("2026-09-20T10:00:00Z");

    @Test
    void confirmationAfterLeaseExpiryCommitsTheReservation() {
        var reservation = reservation();

        reservation.commit(CREATED_AT.plusSeconds(31));

        assertThat(reservation.status()).isEqualTo(ReservationStatus.COMMITTED);
        assertThat(reservation.updatedAt()).isEqualTo(CREATED_AT.plusSeconds(31));
    }

    @Test
    void persistedExpiredReservationAcceptsLateConfirmation() {
        var reservation = reservation();
        ReflectionTestUtils.setField(reservation, "status", ReservationStatus.EXPIRED);

        reservation.commit(CREATED_AT.plusSeconds(60));

        assertThat(reservation.status()).isEqualTo(ReservationStatus.COMMITTED);
    }

    @Test
    void committedConfirmationIsIdempotent() {
        var reservation = reservation();
        reservation.commit(CREATED_AT.plusSeconds(1));

        reservation.commit(CREATED_AT.plusSeconds(10));

        assertThat(reservation.updatedAt()).isEqualTo(CREATED_AT.plusSeconds(1));
    }

    @Test
    void explicitlyReleasedReservationCannotBeCommitted() {
        var reservation = reservation();
        reservation.release("ACCOUNT_CREATION_FAILED", CREATED_AT.plusSeconds(1));

        assertThatThrownBy(() -> reservation.commit(CREATED_AT.plusSeconds(2)))
            .isInstanceOf(DomainException.class).hasFieldOrPropertyWithValue("kind", DomainException.Kind.CONFLICT)
            .hasMessageContaining("released");
    }

    private ClientLifecycleReservation reservation() {
        return new ClientLifecycleReservation(
            UUID.randomUUID(),
            UUID.randomUUID(),
            "SG",
            "actor",
            "idempotency-key",
            30,
            CREATED_AT
        );
    }
}
