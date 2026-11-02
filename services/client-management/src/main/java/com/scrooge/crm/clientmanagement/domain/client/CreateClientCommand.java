package com.scrooge.crm.clientmanagement.domain.client;

import java.time.LocalDate;

public record CreateClientCommand(
    String firstName,
    String lastName,
    LocalDate dateOfBirth,
    String gender,
    String email,
    String phoneNumber,
    String address,
    String city,
    String state,
    String country,
    String postalCode,
    String nric
) {

    @Override
    public String toString() {
        return "CreateClientCommand[nric=<redacted>]";
    }
}
