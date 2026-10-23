package com.scrooge.crm.clientrequest.domain.documents;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** Whether two ways of writing a person's name are the same name: case, order, punctuation and titles do not count. */
final class NameMatch {

    enum Result { SAME, PARTLY, DIFFERENT, MISSING }

    private static final Set<String> TITLES = Set.of("MR", "MRS", "MS", "MDM", "MISS", "DR", "MADAM", "MISTER");

    private NameMatch() {
    }

    static Result compare(String a, String b) {
        Set<String> left = words(a);
        Set<String> right = words(b);
        if (left.isEmpty() || right.isEmpty()) {
            return Result.MISSING;
        }
        if (left.equals(right)) {
            return Result.SAME;
        }
        // One name is the other with a name more or less, such as a middle name or a Christian name.
        if (left.containsAll(right) || right.containsAll(left)) {
            return Result.PARTLY;
        }
        return Result.DIFFERENT;
    }

    static Set<String> words(String name) {
        if (name == null) {
            return Set.of();
        }
        String plain = name.toUpperCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}\\s]", " ");
        return Arrays.stream(plain.trim().split("\\s+")).filter(w -> !w.isEmpty() && !TITLES.contains(w))
            .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
