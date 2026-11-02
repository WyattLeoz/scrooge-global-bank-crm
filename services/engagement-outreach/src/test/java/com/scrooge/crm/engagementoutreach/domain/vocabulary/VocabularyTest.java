package com.scrooge.crm.engagementoutreach.domain.vocabulary;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.attempt.Outcome;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

class VocabularyTest {

    @Test
    void onlyNoAnswerIsUnreached() {
        assertThat(Arrays.stream(Outcome.values()).filter(outcome -> !outcome.isReached()))
                .containsExactly(Outcome.NO_ANSWER);
    }
}
