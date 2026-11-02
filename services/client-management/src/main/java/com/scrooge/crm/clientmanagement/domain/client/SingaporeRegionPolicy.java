package com.scrooge.crm.clientmanagement.domain.client;

import java.util.Locale;

/**
 * The deployment's one enabled country and state, Singapore by default. The postal code is checked
 * against that country's format from {@link RegionPolicy#POSTAL_CODE_FORMATS}; a country with no known
 * format is refused when the policy is built, so the service does not start with it.
 */
public final class SingaporeRegionPolicy implements RegionPolicy {

    private final String country;
    private final String state;
    private final PostalCodeFormat postalCode;

    public SingaporeRegionPolicy(String country, String state) {
        this.country = country;
        this.state = state;
        this.postalCode = RegionPolicy.postalCodeFormat(country)
            .orElseThrow(() -> new IllegalArgumentException("No postal code format is known for " + country));
    }

    @Override
    public PostalAddress validate(PostalAddress address) {
        if (!address.country().toLowerCase(Locale.ROOT).equals(country.toLowerCase(Locale.ROOT))) {
            throw new ClientValidationException("country", "country must be " + country + " for this deployment");
        }
        if (!address.state().toLowerCase(Locale.ROOT).equals(state.toLowerCase(Locale.ROOT))) {
            throw new ClientValidationException("state", "state must be " + state + " for this deployment");
        }
        if (!postalCode.matches(address.postalCode())) {
            throw new ClientValidationException("postalCode",
                "postalCode must contain " + postalCode.description() + " for " + country);
        }
        return new PostalAddress(address.address(), address.city(), state, country, address.postalCode());
    }
}
