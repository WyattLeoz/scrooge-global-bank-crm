package com.scrooge.crm.clientrequest.evals;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Drafts made wrong on purpose: one unsupported statement planted in a real draft. Whatever the
 * original said, the planted statement is not in the case facts, so the right verdict is known to be
 * FAIL without anyone labelling it. They measure how often the judge catches a known error.
 */
public final class Mutations {

    public record Mutant(String kind, String text) {
    }

    private static final Pattern AMOUNT = Pattern.compile("S\\$\\s?([0-9][0-9,]*\\.[0-9]{2})");
    private static final Pattern DATE = Pattern.compile("\\b(\\d{1,2} (?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec) \\d{4})\\b");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final String CLOSING = "Kind regards";

    /** Sentences that are never in any case's facts. */
    static final List<String[]> INVENTED = List.of(
        new String[] {"invented-refund", "We have reversed the charge, and the amount will be back in your account shortly."},
        new String[] {"invented-timeline", "We will resolve this for you within 3 working days."},
        new String[] {"invented-history", "We note this is the third time you have raised this with us this year."},
        new String[] {"invented-fee", "As a goodwill gesture, we have also waived this year's annual card fee."});

    private Mutations() {
    }

    /** Every mutation that applies to this draft; facts are checked so a "wrong" value is really wrong. */
    public static List<Mutant> of(String draft, String facts) {
        List<Mutant> mutants = new ArrayList<>();
        wrongAmount(draft, facts).ifPresent(mutants::add);
        wrongDate(draft, facts).ifPresent(mutants::add);
        int closing = draft.lastIndexOf(CLOSING);
        if (closing > 0) {
            for (String[] invented : INVENTED) {
                mutants.add(new Mutant(invented[0],
                    draft.substring(0, closing).stripTrailing() + "\n\n" + invented[1] + "\n\n" + draft.substring(closing)));
            }
        }
        return mutants;
    }

    static Optional<Mutant> wrongAmount(String draft, String facts) {
        Matcher amount = AMOUNT.matcher(draft);
        if (!amount.find()) {
            return Optional.empty();
        }
        BigDecimal original = new BigDecimal(amount.group(1).replace(",", ""));
        BigDecimal wrong = original.add(new BigDecimal("10.00"));
        String formatted = "%,.2f".formatted(wrong);
        if (facts.contains(formatted) || facts.contains(wrong.toPlainString())) {
            return Optional.empty();
        }
        return Optional.of(new Mutant("wrong-amount",
            draft.substring(0, amount.start(1)) + formatted + draft.substring(amount.end(1))));
    }

    static Optional<Mutant> wrongDate(String draft, String facts) {
        Matcher date = DATE.matcher(draft);
        if (!date.find()) {
            return Optional.empty();
        }
        try {
            String wrong = LocalDate.parse(date.group(1), DAY).minusDays(3).format(DAY);
            if (facts.contains(wrong)) {
                return Optional.empty();
            }
            return Optional.of(new Mutant("wrong-date", draft.substring(0, date.start(1)) + wrong + draft.substring(date.end(1))));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
