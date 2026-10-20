package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.client.ClientValidationException;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PostalAddressTest {

    @Test
    void whitespaceIsNormalizedBeforeBoundaryValidation() {
        PostalAddress address = new PostalAddress(
            "  1   Main Street  ",
            "  Singapore ",
            "Singapore",
            "Singapore",
            "018989"
        );

        assertThat(address.address()).isEqualTo("1 Main Street");
        assertThat(address.city()).isEqualTo("Singapore");
    }

    @Test
    void exactFieldLengthBoundariesAreAccepted() {
        PostalAddress address = new PostalAddress(
            "A".repeat(5),
            "B".repeat(2),
            "C".repeat(50),
            "D".repeat(50),
            "1".repeat(10)
        );

        assertThat(address.address()).hasSize(5);
        assertThat(address.state()).hasSize(50);
    }

    @Test
    void fieldsOutsideLengthBoundariesAreRejected() {
        assertThatThrownBy(() -> new PostalAddress("1234", "City", "State", "Country", "1234"))
            .isInstanceOf(ClientValidationException.class).hasMessageContaining("address");
        assertThatThrownBy(() -> new PostalAddress("12345", "C", "State", "Country", "1234"))
            .isInstanceOf(ClientValidationException.class).hasMessageContaining("city");
        assertThatThrownBy(() -> new PostalAddress("12345", "City", "State", "Country", "123"))
            .isInstanceOf(ClientValidationException.class).hasMessageContaining("postalCode");
        assertThatThrownBy(() -> new PostalAddress(
            "A".repeat(101), "City", "State", "Country", "1234"
        )).isInstanceOf(ClientValidationException.class).hasMessageContaining("address");
    }
}

