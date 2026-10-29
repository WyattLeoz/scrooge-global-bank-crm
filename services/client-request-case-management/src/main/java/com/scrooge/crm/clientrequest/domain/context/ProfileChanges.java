package com.scrooge.crm.clientrequest.domain.context;

import java.util.ArrayList;
import java.util.List;

/**
 * The fields of a client's profile an agent has confirmed should change. A null field is left as it is;
 * blank text counts as null.
 */
public record ProfileChanges(String firstName, String lastName, String email, String phoneNumber, String address, String city,
                             String state, String country, String postalCode) {

    public ProfileChanges {
        firstName = clean(firstName);
        lastName = clean(lastName);
        email = clean(email);
        phoneNumber = clean(phoneNumber);
        address = clean(address);
        city = clean(city);
        state = clean(state);
        country = clean(country);
        postalCode = clean(postalCode);
    }

    public boolean isEmpty() {
        return fields().isEmpty();
    }

    /** Plain-language names of the fields that change, for the case timeline. */
    public List<String> fields() {
        List<String> changed = new ArrayList<>();
        if (firstName != null || lastName != null) changed.add("name");
        if (email != null) changed.add("email");
        if (phoneNumber != null) changed.add("phone number");
        if (address != null || city != null || state != null || country != null || postalCode != null) changed.add("address");
        return changed;
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
