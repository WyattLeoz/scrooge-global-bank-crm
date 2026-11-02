package com.scrooge.crm.clientmanagement.domain.client;

import com.scrooge.crm.clientmanagement.domain.client.ClientValidationException;
import com.scrooge.crm.clientmanagement.domain.client.PostalAddress;
import com.scrooge.crm.clientmanagement.domain.client.SingaporeRegionPolicy;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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

    @Test
    void singaporePostalCodeMessageNamesTheFormat() {
        assertThatThrownBy(() -> policy.validate(address("12345")))
            .hasMessage("postalCode must contain exactly six digits for Singapore");
    }

    @Test
    void eachCountryHasItsOwnPostalCodePattern() {
        assertThat(RegionPolicy.postalCodeFormat("Singapore").orElseThrow().matches("018989")).isTrue();
        assertThat(RegionPolicy.postalCodeFormat(" SINGAPORE ").orElseThrow().matches("01898")).isFalse();
        assertThat(RegionPolicy.postalCodeFormat("Malaysia").orElseThrow().matches("50450")).isTrue();
        assertThat(RegionPolicy.postalCodeFormat("Malaysia").orElseThrow().matches("504500")).isFalse();
        assertThat(RegionPolicy.postalCodeFormat("Australia").orElseThrow().matches("2000")).isTrue();
        assertThat(RegionPolicy.postalCodeFormat("Atlantis")).isEmpty();
    }

    @Test
    void anotherEnabledCountryUsesItsOwnPattern() {
        SingaporeRegionPolicy malaysia = new SingaporeRegionPolicy("Malaysia", "Selangor");
        assertThat(malaysia.validate(new PostalAddress("1 Jalan Ampang", "Kuala Lumpur", "Selangor", "Malaysia",
            "50450")).postalCode()).isEqualTo("50450");
        assertThatThrownBy(() -> malaysia.validate(new PostalAddress("1 Jalan Ampang", "Kuala Lumpur", "Selangor",
            "Malaysia", "504500"))).hasMessage("postalCode must contain exactly five digits for Malaysia");
    }

    @Test
    void aCountryWithNoKnownFormatCannotBeEnabled() {
        assertThatThrownBy(() -> new SingaporeRegionPolicy("Atlantis", "Atlantis"))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Atlantis");
    }

    private PostalAddress address(String postalCode) {
        return new PostalAddress("1 Main Street", "Singapore", "Singapore", "Singapore", postalCode);
    }
}
