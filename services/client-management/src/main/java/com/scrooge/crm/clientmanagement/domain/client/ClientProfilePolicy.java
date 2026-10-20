package com.scrooge.crm.clientmanagement.domain.client;

import java.time.LocalDate;
import java.time.Period;

public final class ClientProfilePolicy {

    public void validateDateOfBirth(LocalDate dateOfBirth, LocalDate today) {
        if (dateOfBirth == null) {
            throw new ClientValidationException("dateOfBirth", "dateOfBirth is required");
        }
        if (!dateOfBirth.isBefore(today)) {
            throw new ClientValidationException("dateOfBirth", "dateOfBirth must be in the past");
        }
        int age = Period.between(dateOfBirth, today).getYears();
        if (age < 18 || age > 100) {
            throw new ClientValidationException("dateOfBirth", "age must be between 18 and 100 years");
        }
    }
}

