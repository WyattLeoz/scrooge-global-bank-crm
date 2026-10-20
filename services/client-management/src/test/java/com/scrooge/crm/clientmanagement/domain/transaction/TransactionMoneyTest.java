package com.scrooge.crm.clientmanagement.domain.transaction;

import com.scrooge.crm.clientmanagement.domain.transaction.TransactionMoney;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TransactionMoneyTest {

    @Test
    void acceptsPositiveFixedPrecisionDecimal() {
        assertThat(TransactionMoney.of(new BigDecimal("1250.5000")).amount())
            .isEqualByComparingTo(new BigDecimal("1250.5000"));
        assertThat(TransactionMoney.of(new BigDecimal("0.0001")).amount())
            .isEqualByComparingTo(new BigDecimal("0.0001"));
    }

    @Test
    void rejectsZeroAndNegativeAmounts() {
        assertThatThrownBy(() -> TransactionMoney.of(BigDecimal.ZERO))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("positive");
        assertThatThrownBy(() -> TransactionMoney.of(new BigDecimal("-1.0000")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("positive");
    }

    @Test
    void rejectsMoreThanFourFractionalDigitsRatherThanRounding() {
        assertThatThrownBy(() -> TransactionMoney.of(new BigDecimal("1.00001")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("four fractional digits");
    }

    @Test
    void rejectsAmountsBeyondFifteenIntegerDigits() {
        assertThatThrownBy(() -> TransactionMoney.of(new BigDecimal("1000000000000000.0000")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("range");
    }

    @Test
    void rejectsNullAmount() {
        assertThatThrownBy(() -> TransactionMoney.of(null))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("required");
    }
}
