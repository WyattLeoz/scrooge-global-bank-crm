package com.scrooge.crm.clientmanagement.domain.client;

import java.time.LocalDate;

public record ClientProfile(
    PersonName firstName,
    PersonName lastName,
    LocalDate dateOfBirth,
    Gender gender,
    EmailAddress email,
    PhoneNumber phoneNumber,
    PostalAddress postalAddress
) {

    public ClientProfile {
        if (firstName == null || lastName == null || dateOfBirth == null || gender == null
            || email == null || phoneNumber == null || postalAddress == null) {
            throw new IllegalArgumentException("client profile fields are required");
        }
    }
}

