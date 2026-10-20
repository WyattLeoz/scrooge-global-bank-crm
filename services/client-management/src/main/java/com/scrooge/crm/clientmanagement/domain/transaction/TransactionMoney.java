package com.scrooge.crm.clientmanagement.domain.transaction;

import java.math.BigDecimal;

/**
 * Fixed-precision {@code NUMERIC(19,4)} money value. Rejects zero, negative values, more than four
 * fractional digits, and values that exceed fifteen integer digits. Binary floating-point storage
 * is prohibited; callers must supply a {@link BigDecimal}.
 */
public record TransactionMoney(BigDecimal amount) {

    private static final int MAX_FRACTION_DIGITS = 4;
    private static final int MAX_INTEGER_DIGITS = 15;

    public TransactionMoney {
        if (amount == null) {
            throw new IllegalArgumentException("amount is required");
        }
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
        if (amount.scale() > MAX_FRACTION_DIGITS) {
            throw new IllegalArgumentException("amount must have at most four fractional digits");
        }
        int integerDigits = amount.precision() - amount.scale();
        if (integerDigits > MAX_INTEGER_DIGITS) {
            throw new IllegalArgumentException("amount exceeds the supported range");
        }
    }

    public static TransactionMoney of(BigDecimal amount) {
        return new TransactionMoney(amount);
    }
}
