package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.client.ClientProfilePolicy;
import com.scrooge.crm.clientmanagement.domain.client.ClientValidationException;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ClientProfilePolicyTest {

    private final ClientProfilePolicy policy = new ClientProfilePolicy();
    private final LocalDate today = LocalDate.of(2026, 9, 15);

    @Test
    void clientIsEligibleOnEighteenthBirthday() {
        assertThatCode(() -> policy.validateDateOfBirth(LocalDate.of(2008, 9, 15), today))
            .doesNotThrowAnyException();
    }

    @Test
    void clientIsIneligibleDayBeforeEighteenthBirthday() {
        assertThatThrownBy(() -> policy.validateDateOfBirth(LocalDate.of(2008, 9, 16), today))
            .isInstanceOf(ClientValidationException.class);
    }

    @Test
    void clientIsEligibleOnHundredthBirthday() {
        assertThatCode(() -> policy.validateDateOfBirth(LocalDate.of(1926, 9, 15), today))
            .doesNotThrowAnyException();
    }

    @Test
    void clientIsIneligibleAfterHundredAndFirstBirthday() {
        assertThatThrownBy(() -> policy.validateDateOfBirth(LocalDate.of(1925, 9, 14), today))
            .isInstanceOf(ClientValidationException.class);
    }

    @Test
    void leapDayAgeUsesCalendarBoundaries() {
        assertThatThrownBy(() -> policy.validateDateOfBirth(
            LocalDate.of(2008, 2, 29),
            LocalDate.of(2026, 2, 28)
        )).isInstanceOf(ClientValidationException.class);
        assertThatCode(() -> policy.validateDateOfBirth(
            LocalDate.of(2008, 2, 29),
            LocalDate.of(2026, 3, 1)
        )).doesNotThrowAnyException();
    }

    @Test
    void todayAndFutureDatesAreRejected() {
        assertThatThrownBy(() -> policy.validateDateOfBirth(today, today))
            .isInstanceOf(ClientValidationException.class);
        assertThatThrownBy(() -> policy.validateDateOfBirth(today.plusDays(1), today))
            .isInstanceOf(ClientValidationException.class);
    }
}

