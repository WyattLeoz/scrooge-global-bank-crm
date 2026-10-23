package com.scrooge.crm.engagementoutreach.domain.campaign.scoring.factors;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import com.scrooge.crm.engagementoutreach.domain.campaign.scoring.ScoringInput;

/** Shared wording for reason texts. */
final class Texts {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private Texts() {
    }

    static String day(ScoringInput input, Instant at) {
        return DAY.format(input.calendar().dateOf(at));
    }

    static String times(long count) {
        return count == 1 ? "1 time" : count + " times";
    }
}
