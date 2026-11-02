package com.scrooge.crm.clientmanagement.domain.client;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * A Singapore NRIC or FIN, normalised and with a correct check letter. The full value exists only in
 * memory between the request and {@link NricProtectionPort}: {@link #toString()} is the mask, so it
 * cannot reach a log or an error message by accident.
 *
 * <p>The check letter follows the de-facto algorithm, as SAP note 2572734 documents it (ICA has not
 * published one): weight the seven digits 2, 7, 6, 5, 4, 3, 2 and add them; add 4 for a T or G prefix
 * and 3 for M; take the remainder r of dividing by 11; the letter is {@code JZIHGFEDCBA}[r] for S and
 * T, {@code XWUTRQPNMLK}[r] for F and G, and {@code XWUTRQPNJLK}[r] for M (the M series, issued from
 * 1 January 2022, differs from F/G only at r = 8). Every weight is coprime with 11, so a single
 * mistyped digit always changes the letter; a swap of the first and last digits does not.
 *
 * <p>The leading digits are not checked against the birth year: they follow it only for citizens
 * registered at birth from 1968, not for permanent residents or naturalised citizens.
 */
public final class Nric {

    private static final Pattern FORMAT = Pattern.compile("^[STFGM][0-9]{7}[A-Z]$");
    private static final Pattern SPACES = Pattern.compile("[\\p{Z}\\s]+");
    private static final int[] WEIGHTS = {2, 7, 6, 5, 4, 3, 2};
    private static final String ST_LETTERS = "JZIHGFEDCBA";
    private static final String FG_LETTERS = "XWUTRQPNMLK";
    private static final String M_LETTERS = "XWUTRQPNJLK";
    static final String INVALID = "nric must be a valid NRIC or FIN";

    private final String value;

    private Nric(String value) {
        this.value = value;
    }

    /** The NRIC/FIN after trimming, removing spaces and upper-casing; rejects a bad format or check letter. */
    public static Nric of(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ClientValidationException("nric", "nric is required");
        }
        String normalised = normalise(raw);
        if (!FORMAT.matcher(normalised).matches() || checkLetter(normalised) != normalised.charAt(8)) {
            throw new ClientValidationException("nric", INVALID);
        }
        return new Nric(normalised);
    }

    /** True when the text, once normalised, is a well-formed NRIC/FIN with the right check letter. */
    public static boolean isValid(String raw) {
        if (raw == null) {
            return false;
        }
        String normalised = normalise(raw);
        return FORMAT.matcher(normalised).matches() && checkLetter(normalised) == normalised.charAt(8);
    }

    /** The masked form of a stored last four characters: {@code *****567A}, or null when there is none. */
    public static String mask(String last4) {
        return last4 == null ? null : "*****" + last4;
    }

    static String normalise(String raw) {
        return SPACES.matcher(raw.trim()).replaceAll("").toUpperCase(Locale.ROOT);
    }

    /** The check letter for the prefix and seven digits of a well-formed value. */
    static char checkLetter(String normalised) {
        char prefix = normalised.charAt(0);
        int sum = 0;
        for (int i = 0; i < WEIGHTS.length; i++) {
            sum += WEIGHTS[i] * (normalised.charAt(i + 1) - '0');
        }
        if (prefix == 'T' || prefix == 'G') {
            sum += 4;
        } else if (prefix == 'M') {
            sum += 3;
        }
        int remainder = sum % 11;
        return switch (prefix) {
            case 'S', 'T' -> ST_LETTERS.charAt(remainder);
            case 'F', 'G' -> FG_LETTERS.charAt(remainder);
            case 'M' -> M_LETTERS.charAt(remainder);
            default -> throw new IllegalArgumentException("Unknown NRIC/FIN prefix");
        };
    }

    /** The full normalised value. Only {@link NricProtectionPort} implementations may read it. */
    public String value() {
        return value;
    }

    /** The last three digits and the check letter, kept in plaintext for the masked display. */
    public String last4() {
        return value.substring(5);
    }

    public String masked() {
        return mask(last4());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Nric nric && nric.value.equals(value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    @Override
    public String toString() {
        return masked();
    }
}
