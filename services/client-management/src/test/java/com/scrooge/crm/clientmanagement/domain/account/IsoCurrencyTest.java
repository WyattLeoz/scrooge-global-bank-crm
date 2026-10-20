package com.scrooge.crm.clientmanagement.domain.account;

import com.scrooge.crm.clientmanagement.domain.account.IsoCurrency;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class IsoCurrencyTest {

    @Test
    void acceptsThreeLetterUppercaseCodesIncludingNonSgd() {
        assertThat(IsoCurrency.of("SGD").code()).isEqualTo("SGD");
        assertThat(IsoCurrency.of("HKD").code()).isEqualTo("HKD");
    }

    @Test
    void rejectsLowercaseAndMalformedCurrencyCodes() {
        assertThatThrownBy(() -> IsoCurrency.of("sgd"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IsoCurrency.of("SGDX"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IsoCurrency.of("sg"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IsoCurrency.of("S1D"))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> IsoCurrency.of(null))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
