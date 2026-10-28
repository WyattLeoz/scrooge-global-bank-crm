package com.scrooge.crm.clientmanagement.domain.onboarding;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Matches Singapore addresses based on 6-digit postal code and optional unit number.
 */
public final class AddressMatch {

    public enum Result {
        SAME,
        DIFFERENT,
        CANNOT_TELL
    }

    private static final Pattern POSTAL_PATTERN = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)");
    private static final Pattern UNIT_PATTERN = Pattern.compile("#\\s*(\\d{1,3})\\s*-\\s*(\\d{1,5}[A-Za-z]?)");
    private static final Pattern UNIT_PARTS_PATTERN = Pattern.compile("^(\\d+)([A-Za-z]?)$");

    private AddressMatch() {}

    /**
     * Compares two Singapore address strings.
     *
     * @param a first address string (e.g. document address)
     * @param b second address string (e.g. client registered address with postal code)
     * @return SAME, DIFFERENT, or CANNOT_TELL
     */
    public static Result compare(String a, String b) {
        if (a == null || a.isBlank() || b == null || b.isBlank()) {
            return Result.CANNOT_TELL;
        }

        String postalA = extractPostalCode(a);
        String postalB = extractPostalCode(b);

        if (postalA == null || postalB == null) {
            return Result.CANNOT_TELL;
        }

        if (!postalA.equals(postalB)) {
            return Result.DIFFERENT;
        }

        String unitA = extractNormalizedUnit(a);
        String unitB = extractNormalizedUnit(b);

        if (unitA != null && unitB != null) {
            return unitA.equalsIgnoreCase(unitB) ? Result.SAME : Result.DIFFERENT;
        }

        if (unitA == null && unitB == null) {
            return Result.SAME;
        }

        return Result.CANNOT_TELL;
    }

    public static String extractPostalCode(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = POSTAL_PATTERN.matcher(text);
        String lastFound = null;
        while (matcher.find()) {
            lastFound = matcher.group(1);
        }
        return lastFound;
    }

    public static String extractNormalizedUnit(String text) {
        if (text == null) {
            return null;
        }
        Matcher matcher = UNIT_PATTERN.matcher(text);
        if (!matcher.find()) {
            return null;
        }
        int floor = Integer.parseInt(matcher.group(1).strip());
        String rawUnit = matcher.group(2).strip().toUpperCase(Locale.ROOT);

        Matcher parts = UNIT_PARTS_PATTERN.matcher(rawUnit);
        if (parts.matches()) {
            int unitNum = Integer.parseInt(parts.group(1));
            String suffix = parts.group(2);
            return floor + "-" + unitNum + suffix;
        }
        return floor + "-" + rawUnit;
    }
}
