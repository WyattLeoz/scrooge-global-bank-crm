package com.scrooge.crm.clientrequest.domain.priority;

import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRule.Conditions;
import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Checking an agent's ordered rules against a case, what makes a rule set valid, and the rules agents start with. */
public final class PriorityRules {

    public static final int MAX_RULES = 20;
    static final int MAX_NAME = 80;
    static final int MAX_WORDS = 20;
    static final int MAX_WORD = 50;

    /** Until an agent saves their own. The order is the priority: 1 first. */
    public static final List<PriorityRule> DEFAULT = List.of(
        rule("Card lost, stolen or not recognised", new Conditions(EnumSet.of(RequestCategory.TRANSACTION_DISPUTE), null,
            List.of("stolen", "lost card", "lost my card", "unauthorised", "unauthorized", "fraud", "scam",
                "don't recognise", "do not recognise", "did not make"), null, null, null, null, null, null)),
        rule("Due within a day", new Conditions(null, null, null, null, null, null, null, null, null, 24)),
        rule("Client waiting over a day", new Conditions(null, null, null, 24, null, null, null, null, null)),
        rule("Large amount", new Conditions(null, null, null, null, null, null, new BigDecimal("1000"), null, null)),
        rule("Category to check", new Conditions(null, null, null, null, null, null, null, true, null)),
        rule("New for over a day", new Conditions(null, EnumSet.of(CaseStatus.NEW), null, null, 1, null, null, null, null)),
        rule("Stuck for 3 days", new Conditions(null, EnumSet.of(CaseStatus.IN_REVIEW, CaseStatus.ESCALATED, CaseStatus.APPROVED),
            null, null, null, 3, null, null, null)),
        rule("Other disputes", new Conditions(EnumSet.of(RequestCategory.TRANSACTION_DISPUTE), null, null, null, null, null, null, null, null)));

    private PriorityRules() {
    }

    /** The first rule the case matches, numbered from 1; empty for a closed case or one no rule matches. */
    public static Optional<PriorityMatch> rank(List<PriorityRule> rules, CaseFacts facts) {
        if (facts.requestCase().status().isTerminal()) {
            return Optional.empty();
        }
        for (int i = 0; i < rules.size(); i++) {
            PriorityRule rule = rules.get(i);
            Optional<List<String>> because = rule.match(facts);
            if (because.isPresent()) {
                return Optional.of(new PriorityMatch(i + 1, rule.name(), because.get()));
            }
        }
        return Optional.empty();
    }

    /** Tidied copies of the rules (names and words trimmed), or a CaseValidationException naming the first problem. */
    public static List<PriorityRule> validate(List<PriorityRule> rules) {
        if (rules == null) {
            throw new CaseValidationException("rules", "Send the rules as a list");
        }
        if (rules.size() > MAX_RULES) {
            throw new CaseValidationException("rules", "At most " + MAX_RULES + " rules");
        }
        return java.util.stream.IntStream.range(0, rules.size()).mapToObj(i -> tidy(i + 1, rules.get(i))).toList();
    }

    private static PriorityRule tidy(int number, PriorityRule rule) {
        String where = "Rule " + number + ": ";
        if (rule == null || rule.when() == null) {
            throw new CaseValidationException("rules", where + "needs at least one condition");
        }
        String name = rule.name() == null ? "" : rule.name().strip();
        if (name.isEmpty() || name.length() > MAX_NAME) {
            throw new CaseValidationException("rules", where + "needs a name of up to " + MAX_NAME + " characters");
        }
        Conditions c = rule.when();
        Set<RequestCategory> categories = nonEmpty(c.categories(), where + "pick at least one category, or leave category out");
        Set<CaseStatus> statuses = nonEmpty(c.statuses(), where + "pick at least one status, or leave status out");
        if (statuses != null && statuses.stream().anyMatch(CaseStatus::isTerminal)) {
            throw new CaseValidationException("rules", where + "closed cases have no priority, so Rejected and Completed cannot be used");
        }
        List<String> words = null;
        if (c.words() != null) {
            words = c.words().stream().filter(w -> w != null && !w.isBlank()).map(String::strip).distinct().toList();
            if (words.isEmpty() || words.size() > MAX_WORDS || words.stream().anyMatch(w -> w.length() > MAX_WORD)) {
                throw new CaseValidationException("rules", where + "give 1 to " + MAX_WORDS + " words or phrases of up to " + MAX_WORD + " characters");
            }
        }
        within(c.clientWaitingHours(), 1, 24 * 365, where + "hours waiting must be 1 to 8760");
        within(c.openForDays(), 1, 365, where + "days open must be 1 to 365");
        within(c.noChangeForDays(), 1, 365, where + "days without change must be 1 to 365");
        within(c.dueWithinHours(), 0, 24 * 365, where + "hours until due must be 0 (overdue) to 8760");
        if (c.amountAtLeast() != null && (c.amountAtLeast().signum() <= 0 || c.amountAtLeast().compareTo(new BigDecimal("1000000000")) > 0)) {
            throw new CaseValidationException("rules", where + "the amount must be more than 0");
        }
        Conditions tidied = new Conditions(categories == null ? null : EnumSet.copyOf(categories),
            statuses == null ? null : EnumSet.copyOf(statuses), words, c.clientWaitingHours(), c.openForDays(), c.noChangeForDays(),
            c.amountAtLeast(), c.categoryUnconfirmed(), c.flagged(), c.dueWithinHours());
        if (tidied.equals(new Conditions(null, null, null, null, null, null, null, null, null, null))) {
            throw new CaseValidationException("rules", where + "needs at least one condition");
        }
        return new PriorityRule(name, tidied);
    }

    private static <T> Set<T> nonEmpty(Set<T> values, String problem) {
        if (values != null && values.isEmpty()) {
            throw new CaseValidationException("rules", problem);
        }
        return values;
    }

    private static void within(Integer value, int min, int max, String problem) {
        if (value != null && (value < min || value > max)) {
            throw new CaseValidationException("rules", problem);
        }
    }

    private static PriorityRule rule(String name, Conditions when) {
        return new PriorityRule(name, when);
    }
}
