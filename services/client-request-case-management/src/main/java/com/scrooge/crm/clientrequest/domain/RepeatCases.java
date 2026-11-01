package com.scrooge.crm.clientrequest.domain;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether an open case looks like a repeat of an earlier one: another open case of the same agent for the same client and
 * category, opened up to {@link #WINDOW} before, that is about the same thing. "About the same thing" is one of: the same
 * email subject, a number both mention (a transaction reference, a card ending, an amount), or mostly the same words. Pure:
 * it only suggests, and the agent decides whether to merge.
 */
public final class RepeatCases {

    public static final Duration WINDOW = Duration.ofDays(30);

    private static final int MIN_SHARED_WORDS = 3;
    private static final double MIN_WORD_OVERLAP = 0.4;
    private static final Pattern NUMBER = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?");
    private static final Pattern WORD = Pattern.compile("[a-z]{4,}");
    private static final Pattern REPLY_PREFIX = Pattern.compile("^(?:(?:re|fw|fwd)\\s*:\\s*)+");
    // Words too common in clients' emails to say two of them are about the same thing.
    private static final Set<String> COMMON = Set.of(
        "about", "account", "after", "again", "also", "bank", "been", "before", "being", "best", "could", "dear", "does", "done",
        "email", "from", "have", "hello", "help", "here", "into", "just", "kind", "know", "like", "make", "many", "more", "much",
        "need", "only", "other", "over", "please", "received", "regards", "said", "same", "sent", "sincerely", "some", "still",
        "such", "than", "thank", "thanks", "that", "their", "them", "then", "there", "these", "they", "this", "those", "today",
        "very", "want", "week", "were", "what", "when", "where", "which", "while", "will", "with", "would", "writing", "wrote",
        "yesterday", "your", "yours");

    private RepeatCases() {
    }

    /** @param reasons why it looks like a repeat, in the agent's words */
    public record Suggestion(RequestCase original, List<String> reasons) {
    }

    /**
     * The closest earlier case {@code requestCase} looks like a repeat of, if any.
     *
     * @param others    the agent's other cases for the client; any that are closed, later or too old are passed over
     * @param dismissed cases the agent said this one is not a repeat of
     */
    public static Optional<Suggestion> find(RequestCase requestCase, Collection<RequestCase> others, Set<UUID> dismissed) {
        if (requestCase.status().isTerminal()) {
            return Optional.empty();
        }
        return others.stream()
            .filter(other -> !other.id().equals(requestCase.id()) && !dismissed.contains(other.id()) && !other.status().isTerminal())
            .filter(other -> other.clientRef().equals(requestCase.clientRef()) && other.category() == requestCase.category())
            .filter(other -> other.createdAt().isBefore(requestCase.createdAt())
                && !other.createdAt().isBefore(requestCase.createdAt().minus(WINDOW)))
            .sorted(Comparator.comparing(RequestCase::createdAt).reversed())
            .flatMap(other -> suggestion(requestCase, other).stream())
            .findFirst();
    }

    /**
     * What two cases have in common, in the agent's words: the same email subject, numbers both mention, mostly the same words.
     * Empty when they share none of these.
     */
    public static List<String> inCommon(RequestCase one, RequestCase other) {
        List<String> alike = new ArrayList<>();
        String subject = subject(one);
        if (!subject.isEmpty() && subject.equals(subject(other))) {
            alike.add("Same email subject");
        }
        Set<String> numbers = numbers(text(one));
        numbers.retainAll(numbers(text(other)));
        if (!numbers.isEmpty()) {
            alike.add("Both mention " + String.join(", ", numbers.stream().limit(3).toList()));
        }
        Set<String> words = words(text(one));
        Set<String> theirs = words(text(other));
        int smaller = Math.min(words.size(), theirs.size());
        words.retainAll(theirs);
        if (words.size() >= MIN_SHARED_WORDS && words.size() >= MIN_WORD_OVERLAP * smaller) {
            alike.add("Similar wording: " + String.join(", ", words.stream().limit(4).toList()));
        }
        return alike;
    }

    private static Optional<Suggestion> suggestion(RequestCase repeat, RequestCase original) {
        List<String> alike = inCommon(repeat, original);
        if (alike.isEmpty()) {
            return Optional.empty();
        }
        List<String> reasons = new ArrayList<>();
        reasons.add("Same client and category, and both still open");
        long days = Duration.between(original.createdAt(), repeat.createdAt()).toDays();
        reasons.add(days == 0 ? "Opened the same day" : "Opened " + days + (days == 1 ? " day" : " days") + " after " + original.caseNumber());
        reasons.addAll(alike);
        return Optional.of(new Suggestion(original, List.copyOf(reasons)));
    }

    private static String text(RequestCase c) {
        return (c.subject() == null ? "" : c.subject() + "\n") + c.details();
    }

    private static String subject(RequestCase c) {
        return c.subject() == null ? "" : REPLY_PREFIX.matcher(c.subject().strip().toLowerCase(Locale.ROOT)).replaceFirst("").strip();
    }

    /** Numbers of four or more digits, in the order they appear, leaving out what reads as a year. */
    private static Set<String> numbers(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            String number = m.group().replace(",", "");
            long digits = number.chars().filter(Character::isDigit).count();
            boolean year = number.length() == 4 && (number.startsWith("19") || number.startsWith("20"));
            if (digits >= 4 && !year) {
                found.add(number);
            }
        }
        return found;
    }

    /** Distinct words of four letters or more, in the order they appear, leaving out the common ones. */
    private static Set<String> words(String text) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            if (!COMMON.contains(m.group())) {
                found.add(m.group());
            }
        }
        return found;
    }
}
