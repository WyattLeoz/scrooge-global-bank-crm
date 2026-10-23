package com.scrooge.crm.engagementoutreach.domain.vocabulary;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import com.scrooge.crm.engagementoutreach.domain.campaign.PriorityTier;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import java.math.BigDecimal;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class VocabularyTest {

    @Test
    void onlyNoAnswerIsUnreached() {
        assertThat(Arrays.stream(Outcome.values()).filter(outcome -> !outcome.isReached()))
                .containsExactly(Outcome.NO_ANSWER);
    }

    @ParameterizedTest
    @CsvSource({"100, HIGH", "70, HIGH", "69, MEDIUM", "45, MEDIUM", "44, LOW", "0, LOW"})
    void tierBoundariesBelongToTheHigherTier(int score, PriorityTier expected) {
        assertThat(PriorityTier.fromScore(score, 70, 45)).isEqualTo(expected);
    }

    @Test
    void tierThresholdsMustBeOrdered() {
        assertThatThrownBy(() -> PriorityTier.fromScore(50, 45, 70)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @CsvSource({
            "0, BELOW_10K", "9999.99, BELOW_10K", "10000, SGD_10K_50K",
            "49999.9999, SGD_10K_50K", "50000, SGD_50K_PLUS", "1000000, SGD_50K_PLUS"})
    void depositBandBoundariesBelongToTheHigherBand(BigDecimal amount, DepositBand expected) {
        assertThat(DepositBand.fromAmount(amount)).isEqualTo(expected);
    }

    @Test
    void depositBandsAreOrdered() {
        assertThat(DepositBand.SGD_50K_PLUS.isAtLeast(DepositBand.SGD_10K_50K)).isTrue();
        assertThat(DepositBand.SGD_10K_50K.isAtLeast(DepositBand.SGD_10K_50K)).isTrue();
        assertThat(DepositBand.BELOW_10K.isAtLeast(DepositBand.SGD_10K_50K)).isFalse();
    }
}
