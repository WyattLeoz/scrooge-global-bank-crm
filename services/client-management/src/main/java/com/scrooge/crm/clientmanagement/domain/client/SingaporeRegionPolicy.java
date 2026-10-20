package com.scrooge.crm.clientmanagement.domain.client;

import java.util.Locale;
import java.util.regex.Pattern;

public final class SingaporeRegionPolicy implements RegionPolicy {

    private static final Pattern POSTAL_CODE = Pattern.compile("^[0-9]{6}$");
    private final String country;
    private final String state;

    public SingaporeRegionPolicy(String country, String state) {
        this.country = country;
        this.state = state;
    }

    @Override
    public PostalAddress validate(PostalAddress address) {
        if (!address.country().toLowerCase(Locale.ROOT).equals(country.toLowerCase(Locale.ROOT))) {
            throw new ClientValidationException("country", "country must be " + country + " for this deployment");
        }
        if (!address.state().toLowerCase(Locale.ROOT).equals(state.toLowerCase(Locale.ROOT))) {
            throw new ClientValidationException("state", "state must be " + state + " for this deployment");
        }
        if (!POSTAL_CODE.matcher(address.postalCode()).matches()) {
            throw new ClientValidationException("postalCode", "postalCode must contain exactly six digits for Singapore");
        }
        return new PostalAddress(address.address(), address.city(), state, country, address.postalCode());
    }
}
