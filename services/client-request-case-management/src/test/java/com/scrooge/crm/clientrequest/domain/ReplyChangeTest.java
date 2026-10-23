package com.scrooge.crm.clientrequest.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReplyChangeTest {

    private static final String DRAFT = "Dear Priya, we are looking into the charge of S$89.90 and will update you soon.";

    @Test
    void aReplySentAsWrittenChangedNothingWhateverItsSpacing() {
        assertThat(ReplyChange.percent(DRAFT, DRAFT)).isZero();
        assertThat(ReplyChange.percent(DRAFT, "  Dear Priya,\nwe are looking into the charge of S$89.90\n\nand will update you soon.  ")).isZero();
    }

    @Test
    void eachWordAddedRemovedOrReplacedCountsAgainstTheLongerText() {
        // 15 words; one replaced.
        assertThat(ReplyChange.percent(DRAFT, DRAFT.replace("soon.", "shortly."))).isEqualTo(7);
        // Five words added to 15: 5 of 20.
        assertThat(ReplyChange.percent(DRAFT, DRAFT + " Thank you for your patience.")).isEqualTo(25);
        assertThat(ReplyChange.percent(DRAFT, "Hi, all sorted, cheers")).isEqualTo(100);
    }

    @Test
    void emptyTextsDoNotBreakIt() {
        assertThat(ReplyChange.percent("", "")).isZero();
        assertThat(ReplyChange.percent(null, "Hello there")).isEqualTo(100);
    }
}
