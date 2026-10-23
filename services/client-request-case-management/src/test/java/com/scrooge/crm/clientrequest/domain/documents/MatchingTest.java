package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class MatchingTest {

    @Test
    void namesMatchWhateverTheirCaseOrderPunctuationOrTitle() {
        assertThat(NameMatch.compare("TAN WEI MING", "Wei Ming Tan")).isEqualTo(NameMatch.Result.SAME);
        assertThat(NameMatch.compare("Mr. Tan Wei-Ming", "tan wei ming")).isEqualTo(NameMatch.Result.SAME);
        assertThat(NameMatch.compare("Mdm Lim Mei Ling", "LIM MEI LING")).isEqualTo(NameMatch.Result.SAME);
    }

    @Test
    void anExtraNameIsPartlyAndAnotherPersonIsDifferent() {
        assertThat(NameMatch.compare("Jason Tan Wei Ming", "Tan Wei Ming")).isEqualTo(NameMatch.Result.PARTLY);
        assertThat(NameMatch.compare("Tan Wei Ming", "Tan Wei Jie")).isEqualTo(NameMatch.Result.DIFFERENT);
        assertThat(NameMatch.compare("", "Tan Wei Ming")).isEqualTo(NameMatch.Result.MISSING);
        assertThat(NameMatch.compare(null, "Tan Wei Ming")).isEqualTo(NameMatch.Result.MISSING);
    }

    @Test
    void addressesAreTheSameHomeWhenPostalCodeAndUnitAgree() {
        assertThat(AddressMatch.compare("Blk 412 Bedok North Ave 2 #05-118 Singapore 460412", "412 BEDOK NTH AVENUE 2, #5-118, S(460412)"))
            .isEqualTo(AddressMatch.Result.SAME);
        assertThat(AddressMatch.compare("Blk 412 Bedok North Ave 2 #05-118 Singapore 460412", "Blk 412 Bedok North Ave 2 #07-118 Singapore 460412"))
            .isEqualTo(AddressMatch.Result.DIFFERENT);
        assertThat(AddressMatch.compare("Blk 23 Jalan Bukit Merah #08-41 Singapore 150023", "Blk 412 Bedok North Ave 2 #05-118 Singapore 460412"))
            .isEqualTo(AddressMatch.Result.DIFFERENT);
        assertThat(AddressMatch.compare("12 Jalan Kembangan Singapore 419123", "12 Jln Kembangan, 419123")).isEqualTo(AddressMatch.Result.SAME);
    }

    @Test
    void anAddressWithoutAPostalCodeOrWithOnlyOneUnitCannotBeTold() {
        assertThat(AddressMatch.compare("Blk 412 Bedok North Ave 2 #05-118", "Blk 412 Bedok North Ave 2 #05-118 Singapore 460412"))
            .isEqualTo(AddressMatch.Result.CANNOT_TELL);
        assertThat(AddressMatch.compare("Blk 412 Bedok North Ave 2 Singapore 460412", "Blk 412 Bedok North Ave 2 #05-118 Singapore 460412"))
            .isEqualTo(AddressMatch.Result.CANNOT_TELL);
    }
}
