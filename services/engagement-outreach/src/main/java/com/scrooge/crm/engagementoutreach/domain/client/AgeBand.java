package com.scrooge.crm.engagementoutreach.domain.client;

import java.time.LocalDate;
import java.time.Period;

/** Ages in five-year bands, so lists can show an age without the date of birth. */
public final class AgeBand {

    private AgeBand() {
    }

    public static int age(LocalDate dateOfBirth, LocalDate today) {
        return Period.between(dateOfBirth, today).getYears();
    }

    /** Five-year bands from 20, e.g. "35-39"; "Under 20" below that. */
    public static String of(int age) {
        if (age < 20) {
            return "Under 20";
        }
        int low = age / 5 * 5;
        return low + "-" + (low + 4);
    }
}
