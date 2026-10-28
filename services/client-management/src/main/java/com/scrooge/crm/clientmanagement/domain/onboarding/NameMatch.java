package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Case-insensitive token-based name matching comparing word sets while ignoring
 * common personal and professional titles and punctuation.
 */
public final class NameMatch {

    public enum Result {
        SAME,
        PARTLY,
        DIFFERENT,
        MISSING
    }

    private static final Set<String> TITLES = Set.of(
        "MR", "MRS", "MS", "MISS", "MDM", "MADAM", "DR", "DOCTOR",
        "PROF", "PROFESSOR", "ASSOC", "ER", "ENG", "SIR", "LADY", "REV", "PHD"
    );

    private NameMatch() {}

    /**
     * Compares two individual name strings.
     */
    public static Result compare(String a, String b) {
        Set<String> tokensA = tokenize(a);
        Set<String> tokensB = tokenize(b);

        if (tokensA.isEmpty() || tokensB.isEmpty()) {
            return Result.MISSING;
        }

        if (tokensA.equals(tokensB)) {
            return Result.SAME;
        }

        boolean hasCommon = tokensA.stream().anyMatch(tokensB::contains);
        if (hasCommon) {
            return Result.PARTLY;
        }

        return Result.DIFFERENT;
    }

    /**
     * Compares a list of candidate names extracted from a document against a target name.
     * Returns the best match result (SAME > PARTLY > DIFFERENT > MISSING).
     */
    public static Result compareAny(List<String> candidates, String target) {
        if (candidates == null || candidates.isEmpty()) {
            return Result.MISSING;
        }

        Result best = Result.MISSING;
        boolean sawDifferent = false;
        boolean sawPartly = false;

        for (String candidate : candidates) {
            Result r = compare(candidate, target);
            if (r == Result.SAME) {
                return Result.SAME;
            } else if (r == Result.PARTLY) {
                sawPartly = true;
            } else if (r == Result.DIFFERENT) {
                sawDifferent = true;
            }
        }

        if (sawPartly) {
            return Result.PARTLY;
        }
        if (sawDifferent) {
            return Result.DIFFERENT;
        }
        return best;
    }

    public static Set<String> tokenize(String input) {
        if (input == null || input.isBlank()) {
            return Collections.emptySet();
        }
        String cleaned = input.replaceAll("[\\p{Punct}]", " ");
        return Arrays.stream(cleaned.split("\\s+"))
            .map(s -> s.toUpperCase(Locale.ROOT).strip())
            .filter(s -> !s.isEmpty() && !TITLES.contains(s))
            .collect(Collectors.toSet());
    }
}
