package com.scrooge.crm.clientrequest.domain.documents;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether two Singapore addresses are the same home. A postal code identifies the building and the unit
 * number the home in it, so those decide; how the street is written does not.
 */
final class AddressMatch {

    enum Result { SAME, DIFFERENT, CANNOT_TELL }

    private static final Pattern POSTAL = Pattern.compile("(?<!\\d)(\\d{6})(?!\\d)");
    private static final Pattern UNIT = Pattern.compile("#\\s*(\\d{1,3})\\s*-\\s*(\\d{1,5}[A-Z]?)", Pattern.CASE_INSENSITIVE);

    private AddressMatch() {
    }

    static Result compare(String a, String b) {
        Optional<String> postalA = postal(a);
        Optional<String> postalB = postal(b);
        if (postalA.isEmpty() || postalB.isEmpty()) {
            return Result.CANNOT_TELL;
        }
        if (!postalA.get().equals(postalB.get())) {
            return Result.DIFFERENT;
        }
        Optional<String> unitA = unit(a);
        Optional<String> unitB = unit(b);
        if (unitA.isPresent() && unitB.isPresent()) {
            return unitA.get().equals(unitB.get()) ? Result.SAME : Result.DIFFERENT;
        }
        // A landed house has no unit number; one written with and one without is the same building, maybe not the same home.
        return unitA.isEmpty() && unitB.isEmpty() ? Result.SAME : Result.CANNOT_TELL;
    }

    static Optional<String> postal(String address) {
        if (address == null) return Optional.empty();
        Matcher m = POSTAL.matcher(address);
        String last = null;
        while (m.find()) last = m.group(1);  // the postal code ends a Singapore address
        return Optional.ofNullable(last);
    }

    static Optional<String> unit(String address) {
        if (address == null) return Optional.empty();
        Matcher m = UNIT.matcher(address);
        return m.find() ? Optional.of(Integer.parseInt(m.group(1)) + "-" + m.group(2).toUpperCase()) : Optional.empty();
    }
}
