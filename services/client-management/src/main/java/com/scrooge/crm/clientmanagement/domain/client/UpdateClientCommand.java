package com.scrooge.crm.clientmanagement.domain.client;

import java.time.LocalDate;
import java.util.UUID;

public record UpdateClientCommand(
    UUID clientId,
    Long recordVersion,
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
