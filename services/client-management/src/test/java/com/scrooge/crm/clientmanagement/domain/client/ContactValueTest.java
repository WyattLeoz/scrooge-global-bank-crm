package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.client.ClientValidationException;
import com.scrooge.crm.clientmanagement.domain.client.EmailAddress;
import com.scrooge.crm.clientmanagement.domain.client.PhoneNumber;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ContactValueTest {

    @Test
    void emailIsTrimmedAndCaseNormalized() {
        assertThat(new EmailAddress("  PERSON@Example.COM ").value()).isEqualTo("person@example.com");
    }

    @Test
    void invalidEmailIsRejected() {
        assertThatThrownBy(() -> new EmailAddress("person@example"))
            .isInstanceOf(ClientValidationException.class);
    }

    @Test
    void phoneInInternationalFormIsAccepted() {
        assertThat(new PhoneNumber("+6591234567").value()).isEqualTo("+6591234567");
        assertThat(new PhoneNumber(" +6591234567 ").value()).isEqualTo("+6591234567");
    }

    @Test
    void phoneAcceptsTenAndFifteenDigitBoundaries() {
        assertThat(new PhoneNumber("+1234567890").value()).isEqualTo("+1234567890");
        assertThat(new PhoneNumber("+123456789012345").value()).isEqualTo("+123456789012345");
    }

    @Test
    void phoneWithoutPlusOrWithSeparatorsIsRejected() {
        for (String phone : List.of("91234567", "6591234567", "+65 9123 4567", "+65-9123-4567", "+65 (9123) 4567",
            "+65.8123.4567", "+١٢٣٤٥٦٧٨٩٠")) {
            assertThatThrownBy(() -> new PhoneNumber(phone)).as(phone).isInstanceOf(ClientValidationException.class);
        }
    }

    @Test
    void phoneRejectsOutsideDigitBoundaries() {
        assertThatThrownBy(() -> new PhoneNumber("+123456789")).isInstanceOf(ClientValidationException.class);
        assertThatThrownBy(() -> new PhoneNumber("+1234567890123456")).isInstanceOf(ClientValidationException.class);
        assertThatThrownBy(() -> new PhoneNumber(null)).isInstanceOf(ClientValidationException.class);
    }
}

