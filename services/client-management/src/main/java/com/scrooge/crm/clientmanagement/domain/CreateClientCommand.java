package com.scrooge.crm.clientmanagement.domain;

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
    String postalCode
) {
}
