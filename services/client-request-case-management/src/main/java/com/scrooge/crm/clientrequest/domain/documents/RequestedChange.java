package com.scrooge.crm.clientrequest.domain.documents;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The change a client's email asks for, read by plain rules where they are enough. */
final class RequestedChange {

    private static final Pattern POSTAL = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)");
    private static final Pattern UNIT = Pattern.compile("#\\s*\\d{1,3}\\s*-\\s*\\d{1,5}[A-Z]?", Pattern.CASE_INSENSITIVE);

    private RequestedChange() {
    }

    /**
     * The new address, as its unit number and postal code, which are what decide whether two Singapore addresses are
     * the same home. Only when the email gives exactly one postal code (and at most one unit): with two, such as old
     * and new, plain rules cannot tell which is which.
     */
    static Optional<String> address(String email) {
        if (email == null) return Optional.empty();
        Set<String> postals = all(POSTAL, email, 1);
        Set<String> units = all(UNIT, email, 0);
        if (postals.size() != 1 || units.size() > 1) return Optional.empty();
        String unit = units.isEmpty() ? "" : units.iterator().next().replaceAll("\\s", "") + ", ";
        return Optional.of(unit + "Singapore " + postals.iterator().next());
    }

    private static Set<String> all(Pattern pattern, String text, int group) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = pattern.matcher(text);
        while (m.find()) found.add(m.group(group));
        return found;
    }
}
