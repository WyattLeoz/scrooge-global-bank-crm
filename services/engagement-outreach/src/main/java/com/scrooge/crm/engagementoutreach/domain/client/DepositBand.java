package com.scrooge.crm.engagementoutreach.domain.client;

import java.math.BigDecimal;

/**
 * Coarse band of a client's total initial deposit, used by campaign criteria. Ordered, so
 * criteria can say "at least SGD_10K_50K". Boundaries belong to the band above: exactly
 * SGD 10,000 is SGD_10K_50K and exactly SGD 50,000 is SGD_50K_PLUS.
 */
public enum DepositBand {
    BELOW_10K, SGD_10K_50K, SGD_50K_PLUS;

    private static final BigDecimal TEN_THOUSAND = BigDecimal.valueOf(10_000);
    private static final BigDecimal FIFTY_THOUSAND = BigDecimal.valueOf(50_000);

    public static DepositBand fromAmount(BigDecimal amountSgd) {
        if (amountSgd.compareTo(FIFTY_THOUSAND) >= 0) {
            return SGD_50K_PLUS;
        }
        return amountSgd.compareTo(TEN_THOUSAND) >= 0 ? SGD_10K_50K : BELOW_10K;
    }

    public boolean isAtLeast(DepositBand other) {
        return compareTo(other) >= 0;
    }
}
