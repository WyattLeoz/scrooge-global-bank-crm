package com.scrooge.crm.clientmanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class PersonNameTest {

    @Test
    void unicodeLettersMarksAndSpacesAreNormalized() {
        PersonName name = PersonName.of("  Jose\u0301\u2003 Tan  ", "firstName");

        assertThat(name.value()).isEqualTo("José Tan");
    }

    @Test
    void nameAcceptsExactlyTwoCodePoints() {
        assertThat(PersonName.of("李明", "firstName").value()).isEqualTo("李明");
    }

    @Test
    void nameAcceptsExactlyFiftyCodePoints() {
        assertThat(PersonName.of("A".repeat(50), "firstName").value()).hasSize(50);
    }

    @Test
    void nameRejectsBelowMinimumLength() {
        assertThatThrownBy(() -> PersonName.of("A", "firstName"))
            .isInstanceOf(ClientValidationException.class)
            .hasMessageContaining("firstName");
    }

    @Test
    void nameRejectsAboveMaximumLength() {
        assertThatThrownBy(() -> PersonName.of("A".repeat(51), "lastName"))
            .isInstanceOf(ClientValidationException.class)
            .hasMessageContaining("lastName");
    }

    @Test
    void nameRejectsPunctuationAndDigits() {
        assertThatThrownBy(() -> PersonName.of("Jane2", "firstName"))
            .isInstanceOf(ClientValidationException.class);
        assertThatThrownBy(() -> PersonName.of("O'Neil", "lastName"))
            .isInstanceOf(ClientValidationException.class);
    }
}

