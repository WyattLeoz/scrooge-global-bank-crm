package com.scrooge.crm.clientrequest.domain.priority;

import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.context.TransactionInsights;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * One of an agent's priority rules: a name and conditions that must all hold. Rules are checked in the
 * agent's order and a case takes the number of the first it matches, so the same case always gets the
 * same priority for the same reasons. No model is involved in checking.
 *
 * @param name what the agent calls it, shown next to the case's priority
 */
public record PriorityRule(String name, Conditions when) {

    /**
     * Every condition given must hold; a null one is not checked.
     *
     * @param categories          the case is in one of these categories
     * @param statuses            the case is in one of these statuses
     * @param words               the email (subject, request or the client's latest email) mentions any of these
     * @param clientWaitingHours  the client's latest email has had no reply for at least this long
     * @param openForDays         the case was opened at least this long ago
     * @param noChangeForDays     nothing on the case has changed for at least this long
     * @param amountAtLeast       the email mentions an amount (S$, SGD or $) of at least this much
     * @param categoryUnconfirmed true: the automatic category still needs confirming; false: it does not
     * @param flagged             true: the agent flagged it; false: they did not
     * @param dueWithinHours      the case is due within this many hours, or already overdue; 0 for overdue only.
     *                            Left out of saved rules when not used, so the previous release can still read them.
     */
    public record Conditions(
        Set<RequestCategory> categories,
        Set<CaseStatus> statuses,
        List<String> words,
        Integer clientWaitingHours,
        Integer openForDays,
        Integer noChangeForDays,
        BigDecimal amountAtLeast,
        Boolean categoryUnconfirmed,
        Boolean flagged,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer dueWithinHours
    ) {

        public Conditions(Set<RequestCategory> categories, Set<CaseStatus> statuses, List<String> words, Integer clientWaitingHours,
                          Integer openForDays, Integer noChangeForDays, BigDecimal amountAtLeast, Boolean categoryUnconfirmed,
                          Boolean flagged) {
            this(categories, statuses, words, clientWaitingHours, openForDays, noChangeForDays, amountAtLeast, categoryUnconfirmed,
                flagged, null);
        }
    }

    /** Why the case matches, one phrase per condition, or empty when it does not. */
    public Optional<List<String>> match(CaseFacts facts) {
        Conditions c = when;
        RequestCase rc = facts.requestCase();
        List<String> because = new ArrayList<>();
        if (c.categories() != null) {
            if (!c.categories().contains(rc.category())) return Optional.empty();
            because.add("category is " + label(rc.category().name()));
        }
        if (c.statuses() != null) {
            if (!c.statuses().contains(rc.status())) return Optional.empty();
            because.add("status is " + label(rc.status().name()));
        }
        if (c.words() != null) {
            String text = facts.text();
            Optional<String> found = c.words().stream().filter(word -> mentions(text, word)).findFirst();
            if (found.isEmpty()) return Optional.empty();
            because.add("the email mentions \"" + found.get() + "\"");
        }
        if (c.clientWaitingHours() != null) {
            CaseMessage latest = facts.latest();
            if (latest == null || latest.direction() != CaseMessage.Direction.INBOUND) return Optional.empty();
            long hours = Duration.between(latest.occurredAt(), facts.now()).toHours();
            if (hours < c.clientWaitingHours()) return Optional.empty();
            because.add("the client has waited " + hours + " hours for a reply");
        }
        if (c.openForDays() != null) {
            long days = Duration.between(rc.createdAt(), facts.now()).toDays();
            if (days < c.openForDays()) return Optional.empty();
            because.add("open for " + days + (days == 1 ? " day" : " days"));
        }
        if (c.noChangeForDays() != null) {
            long days = Duration.between(rc.updatedAt(), facts.now()).toDays();
            if (days < c.noChangeForDays()) return Optional.empty();
            because.add("no change for " + days + (days == 1 ? " day" : " days"));
        }
        if (c.amountAtLeast() != null) {
            Optional<BigDecimal> largest = TransactionInsights.amountsMentioned(facts.text()).stream().max(BigDecimal::compareTo);
            if (largest.isEmpty() || largest.get().compareTo(c.amountAtLeast()) < 0) return Optional.empty();
            because.add("the email mentions " + TransactionInsights.money(largest.get()));
        }
        if (c.categoryUnconfirmed() != null) {
            if (rc.categoryNeedsReview() != c.categoryUnconfirmed()) return Optional.empty();
            because.add(c.categoryUnconfirmed() ? "the category is not confirmed" : "the category is confirmed");
        }
        if (c.flagged() != null) {
            if (facts.flagged() != c.flagged()) return Optional.empty();
            because.add(c.flagged() ? "you flagged it" : "not flagged");
        }
        if (c.dueWithinHours() != null) {
            if (rc.dueAt() == null) return Optional.empty();
            if (facts.now().isBefore(rc.dueAt())) {
                long hours = Duration.between(facts.now(), rc.dueAt()).toHours();
                if (hours >= c.dueWithinHours()) return Optional.empty();
                because.add(hours == 0 ? "due within the hour" : "due in " + hours + (hours == 1 ? " hour" : " hours"));
            } else {
                long late = Duration.between(rc.dueAt(), facts.now()).toHours();
                because.add(late == 0 ? "just past its due time" : "overdue by " + late + (late == 1 ? " hour" : " hours"));
            }
        }
        return Optional.of(List.copyOf(because));
    }

    /** A whole word or phrase, any case: "lost card" matches "Lost card!" but "lost" does not match "lostcard". */
    static boolean mentions(String text, String word) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(word.strip()) + "(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE).matcher(text).find();
    }

    private static String label(String constant) {
        String words = constant.toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    /** Readable summary of the conditions, for the rules editor and the AI's prompt. */
    public String describe() {
        Conditions c = when;
        List<String> parts = new ArrayList<>();
        if (c.categories() != null) parts.add("category in " + c.categories().stream().map(e -> label(e.name())).collect(Collectors.joining(", ")));
        if (c.statuses() != null) parts.add("status in " + c.statuses().stream().map(e -> label(e.name())).collect(Collectors.joining(", ")));
        if (c.words() != null) parts.add("mentions any of " + c.words());
        if (c.clientWaitingHours() != null) parts.add("client waiting " + c.clientWaitingHours() + "+ hours");
        if (c.openForDays() != null) parts.add("open " + c.openForDays() + "+ days");
        if (c.noChangeForDays() != null) parts.add("no change " + c.noChangeForDays() + "+ days");
        if (c.amountAtLeast() != null) parts.add("amount at least " + TransactionInsights.money(c.amountAtLeast()));
        if (c.categoryUnconfirmed() != null) parts.add(c.categoryUnconfirmed() ? "category unconfirmed" : "category confirmed");
        if (c.flagged() != null) parts.add(c.flagged() ? "flagged" : "not flagged");
        if (c.dueWithinHours() != null) parts.add(c.dueWithinHours() == 0 ? "overdue" : "due within " + c.dueWithinHours() + " hours");
        return String.join("; ", parts);
    }
}
