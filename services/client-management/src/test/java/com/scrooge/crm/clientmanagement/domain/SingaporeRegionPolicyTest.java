package com.scrooge.crm.clientmanagement.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SingaporeRegionPolicyTest {

    private final SingaporeRegionPolicy policy = new SingaporeRegionPolicy("Singapore", "Singapore");

    @Test
    void singaporeAddressIsCanonicalized() {
        PostalAddress address = policy.validate(new PostalAddress(
            "1 Marina Boulevard",
            "Singapore",
            "singapore",
            "SINGAPORE",
            "018989"
        ));

        assertThat(address.state()).isEqualTo("Singapore");
        assertThat(address.country()).isEqualTo("Singapore");
        assertThat(address.postalCode()).isEqualTo("018989");
    }

    @Test
    void singaporePostalCodeRequiresExactlySixDigits() {
        assertThatThrownBy(() -> policy.validate(address("12345")))
            .isInstanceOf(ClientValidationException.class);
        assertThatThrownBy(() -> policy.validate(address("1234567")))
            .isInstanceOf(ClientValidationException.class);
        assertThatThrownBy(() -> policy.validate(address("A23456")))
            .isInstanceOf(ClientValidationException.class);
    }

    @Test
    void deploymentRejectsOtherCountriesAndStates() {
        assertThatThrownBy(() -> policy.validate(new PostalAddress(
            "1 Main Street", "Johor", "Johor", "Malaysia", "123456"
        ))).isInstanceOf(ClientValidationException.class).hasMessageContaining("country");
        assertThatThrownBy(() -> policy.validate(new PostalAddress(
            "1 Main Street", "Singapore", "Central", "Singapore", "123456"
        ))).isInstanceOf(ClientValidationException.class).hasMessageContaining("state");
    }

    private PostalAddress address(String postalCode) {
        return new PostalAddress("1 Main Street", "Singapore", "Singapore", "Singapore", postalCode);
    }
}
