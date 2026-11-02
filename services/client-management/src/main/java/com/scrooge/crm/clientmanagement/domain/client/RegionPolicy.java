package com.scrooge.crm.clientmanagement.domain.client;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public interface RegionPolicy {

    /**
     * Postal code formats by country, keyed by the lower-case country name. A deployment enables one
     * country (Singapore today); the others are here so enabling one is configuration, not code. The
     * frontend keeps the same map in {@code src/lib/postalCodes.ts}.
     */
    Map<String, PostalCodeFormat> POSTAL_CODE_FORMATS = Map.of(
        "singapore", new PostalCodeFormat(Pattern.compile("^[0-9]{6}$"), "exactly six digits"),
        "malaysia", new PostalCodeFormat(Pattern.compile("^[0-9]{5}$"), "exactly five digits"),
        "indonesia", new PostalCodeFormat(Pattern.compile("^[0-9]{5}$"), "exactly five digits"),
        "thailand", new PostalCodeFormat(Pattern.compile("^[0-9]{5}$"), "exactly five digits"),
        "vietnam", new PostalCodeFormat(Pattern.compile("^[0-9]{6}$"), "exactly six digits"),
        "philippines", new PostalCodeFormat(Pattern.compile("^[0-9]{4}$"), "exactly four digits"),
        "australia", new PostalCodeFormat(Pattern.compile("^[0-9]{4}$"), "exactly four digits")
    );

    /** The postal code format for a country, if one is known. */
    static Optional<PostalCodeFormat> postalCodeFormat(String country) {
        return country == null ? Optional.empty()
            : Optional.ofNullable(POSTAL_CODE_FORMATS.get(country.strip().toLowerCase(Locale.ROOT)));
    }

    PostalAddress validate(PostalAddress address);

    /** A country's postal code pattern, and how to describe it in an error. */
    record PostalCodeFormat(Pattern pattern, String description) {

        public boolean matches(String postalCode) {
            return postalCode != null && pattern.matcher(postalCode).matches();
        }
    }
}
