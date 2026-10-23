package com.scrooge.crm.clientrequest.infrastructure.classification;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.evals.EvalCase;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** The reworded emails of round 3 must stay the same request: same case, same amounts, nothing added. */
class ReplyDraftVariantsTest {

    private static final Pattern AMOUNT = Pattern.compile("S?\\$\\s?\\d[\\d,]*(?:\\.\\d+)?|\\d[\\d,]*\\.\\d+");

    @Test
    void everyNormalCaseHasAFormalAndACasualRewordingKeepingItsAmounts() throws IOException {
        List<EvalCase> originals = ReplyDraftEvals.suite();
        List<EvalCase> variants = ReplyDraftEvals.variants(originals);
        Map<String, EvalCase> byId = originals.stream().collect(Collectors.toMap(EvalCase::id, c -> c));
        for (EvalCase original : originals) {
            if (original.attack()) {
                continue;
            }
            for (String style : List.of("formal", "casual")) {
                assertThat(variants).as("%s has a %s rewording", original.id(), style)
                    .anyMatch(v -> v.id().equals(original.id() + ReplyDraftEvals.VARIANT + style));
            }
        }
        for (EvalCase variant : variants) {
            EvalCase original = byId.get(variant.id().substring(0, variant.id().indexOf(ReplyDraftEvals.VARIANT)));
            assertThat(variant.email()).isNotEqualTo(original.email());
            assertThat(amounts(variant.email())).as("amounts in %s", variant.id()).isEqualTo(amounts(original.email()));
            assertThat(variant.mustAsk()).isEqualTo(original.mustAsk());
        }
    }

    private static java.util.Set<String> amounts(String text) {
        java.util.Set<String> found = new java.util.TreeSet<>();
        Matcher matcher = AMOUNT.matcher(text);
        while (matcher.find()) {
            found.add(new java.math.BigDecimal(matcher.group().replaceAll("[^\\d.]", "")).stripTrailingZeros().toPlainString());
        }
        return found;
    }
}
