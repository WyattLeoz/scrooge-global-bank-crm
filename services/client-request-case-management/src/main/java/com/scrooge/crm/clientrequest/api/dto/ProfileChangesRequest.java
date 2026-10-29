package com.scrooge.crm.clientrequest.api.dto;

import com.scrooge.crm.clientrequest.domain.context.ProfileChanges;
import jakarta.validation.constraints.Size;

/** The profile fields an agent confirmed when completing a personal-details case. Fields left out or blank stay as they are. */
public record ProfileChangesRequest(
    @Size(max = 50) String firstName,
    @Size(max = 50) String lastName,
    @Size(max = 254) String email,
    @Size(max = 30) String phoneNumber,
    @Size(max = 100) String address,
    @Size(max = 50) String city,
    @Size(max = 50) String state,
    @Size(max = 50) String country,
    @Size(max = 10) String postalCode
) {

    public ProfileChanges toChanges() {
        return new ProfileChanges(firstName, lastName, email, phoneNumber, address, city, state, country, postalCode);
    }
}
