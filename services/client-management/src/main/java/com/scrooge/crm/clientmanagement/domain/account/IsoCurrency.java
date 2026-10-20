package com.scrooge.crm.clientmanagement.domain.account;

import java.util.regex.Pattern;

/**
 * ISO 4217 currency code copied from the source. The code must already be three uppercase letters,
 * matching the frozen contract pattern {@code ^[A-Z]{3}$}. It is not fixed to a single currency
 * because each legal-entity deployment may use a different currency.
 */
public record IsoCurrency(String code) {

    private static final Pattern ISO_4217 = Pattern.compile("^[A-Z]{3}$");

    public IsoCurrency {
        if (code == null || !ISO_4217.matcher(code).matches()) {
            throw new IllegalArgumentException("currency must be a three-letter uppercase ISO 4217 code");
        }
    }

    public static IsoCurrency of(String code) {
        return new IsoCurrency(code);
    }
}
