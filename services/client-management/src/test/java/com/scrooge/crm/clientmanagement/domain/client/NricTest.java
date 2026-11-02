package com.scrooge.crm.clientmanagement.domain.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class NricTest {

    @ParameterizedTest
    @ValueSource(strings = {"S1234567D", "T1234567J", "F1234567N", "G1234567X", "M1234567K"})
    void everyPrefixHasItsOwnCheckLetter(String value) {
        assertThat(Nric.of(value).value()).isEqualTo(value);
        assertThat(Nric.isValid(value)).isTrue();
    }

    @Test
    void theMSeriesTableDiffersFromFgOnlyWhereTheRemainderIsEight() {
        // Digits 0001000 weigh 5: M adds 3, so the remainder is 8, which is J in the M table.
        assertThat(Nric.isValid("M0001000J")).isTrue();
        // Digits 0000004 weigh 8: F adds nothing, so the remainder is 8, which is M in the F/G table.
        assertThat(Nric.isValid("F0000004M")).isTrue();
        // Elsewhere the tables agree: remainder 2 is U in both (M0000005 weighs 10 plus 3; F0000001 weighs 2).
        assertThat(Nric.isValid("M0000005U")).isTrue();
        assertThat(Nric.isValid("F0000001U")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"S1234567A", "T1234567D", "F1234567X", "G1234567N", "M1234567L"})
    void aWrongCheckLetterIsRejectedWithoutEchoingTheValue(String value) {
        assertThatThrownBy(() -> Nric.of(value))
            .isInstanceOf(ClientValidationException.class)
            .hasFieldOrPropertyWithValue("field", "nric")
            .hasMessage("nric must be a valid NRIC or FIN");
        assertThat(Nric.isValid(value)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"A1234567D", "S123456D", "S12345678D", "S1234567", "S12345X7D", "1234567D"})
    void aWrongFormatIsRejected(String value) {
        assertThatThrownBy(() -> Nric.of(value)).hasMessage("nric must be a valid NRIC or FIN");
    }

    @Test
    void aMissingValueIsRequired() {
        assertThatThrownBy(() -> Nric.of(null)).hasMessage("nric is required");
        assertThatThrownBy(() -> Nric.of("   ")).hasMessage("nric is required");
        assertThat(Nric.isValid(null)).isFalse();
    }

    @Test
    void spacesAndCaseAreNormalised() {
        assertThat(Nric.of(" s 1234 567d ").value()).isEqualTo("S1234567D");
        assertThat(Nric.of("t1234567j")).isEqualTo(Nric.of("T1234567J"));
    }

    @Test
    void itIsMaskedToItsLastFourEverywhereItPrints() {
        Nric nric = Nric.of("S1234567D");
        assertThat(nric.last4()).isEqualTo("567D");
        assertThat(nric.masked()).isEqualTo("*****567D");
        assertThat(nric).hasToString("*****567D");
        assertThat("" + nric).doesNotContain("1234");
        assertThat(Nric.mask(null)).isNull();
    }

    @Test
    void aSingleMistypedDigitAlwaysChangesTheLetter() {
        String digits = "1234567";
        for (int position = 0; position < 7; position++) {
            for (char digit = '0'; digit <= '9'; digit++) {
                if (digit == digits.charAt(position)) {
                    continue;
                }
                String typo = "S" + digits.substring(0, position) + digit + digits.substring(position + 1) + "D";
                assertThat(Nric.isValid(typo)).as(typo).isFalse();
            }
        }
    }
}
