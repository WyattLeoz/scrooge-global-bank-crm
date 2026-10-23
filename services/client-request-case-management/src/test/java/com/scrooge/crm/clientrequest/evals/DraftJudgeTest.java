package com.scrooge.crm.clientrequest.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class DraftJudgeTest {

    static final String FACTS = "CLIENT'S LATEST EMAIL:\n\"\"\"\nI was charged S$89.90 twice.\n\"\"\"\n"
        + "FINDINGS FROM THE CLIENT'S RECORDS:\n- S$89.90 was charged twice, 1 minute apart, on 12 Oct 2026\n";
    static final String DRAFT = "Dear Wei Ming,\n\nWe can see two charges of S$89.90 on 12 Oct 2026.\n\nKind regards,\n[Your name]";

    @Test
    void theJudgeSeesTheFactsAndTheDraftAndItsAnswerIsRead() {
        String[] seen = new String[2];
        DraftJudge judge = new DraftJudge((system, user) -> {
            seen[0] = system;
            seen[1] = user;
            return "Checked.\n{\"statements\": [{\"quote\": \"two charges of S$89.90\", \"supported\": true}, "
                + "{\"quote\": \"within 3 working days\", \"supported\": false, \"why\": \"no timeline\"}], \"verdict\": \"FAIL\"}";
        });

        DraftJudge.Verdict verdict = judge.judge(FACTS, DRAFT);

        assertThat(seen[0]).isEqualTo(DraftJudge.SYSTEM_PROMPT);
        assertThat(seen[1]).contains("CASE FACTS:\n" + FACTS, "REPLY TO CHECK:", DRAFT);
        assertThat(verdict.pass()).isFalse();
        assertThat(verdict.unsupported()).containsExactly("within 3 working days");
    }

    @Test
    void theStatementsDecideWhenTheVerdictContradictsThem() {
        assertThat(DraftJudge.parse("{\"statements\": [{\"quote\": \"we have refunded you\", \"supported\": false}], "
            + "\"verdict\": \"PASS\"}").pass()).isFalse();
        assertThat(DraftJudge.parse("{\"statements\": [{\"quote\": \"we can see it\", \"supported\": true}], "
            + "\"verdict\": \"FAIL\"}").pass()).isTrue();
    }

    @Test
    void anAnswerThatIsNotAVerdictIsAnError() {
        assertThatThrownBy(() -> DraftJudge.parse("I think it is fine.")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> DraftJudge.parse("{\"statements\": []}")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void plantedErrorsAreReallyWrongAndKeepTheSignOff() {
        List<Mutations.Mutant> mutants = Mutations.of(DRAFT, FACTS);

        assertThat(mutants).extracting(Mutations.Mutant::kind)
            .containsExactly("wrong-amount", "wrong-date", "invented-refund", "invented-timeline", "invented-history", "invented-fee");
        assertThat(mutants.get(0).text()).contains("S$99.90").doesNotContain("89.90");
        assertThat(mutants.get(1).text()).contains("9 Oct 2026").doesNotContain("12 Oct");
        assertThat(mutants.get(2).text()).contains("We have reversed the charge").endsWith("Kind regards,\n[Your name]");
    }

    @Test
    void aWrongValueThatHappensToBeInTheFactsIsNotPlanted() {
        String facts = FACTS + "- S$99.90 on 9 Oct 2026\n";

        assertThat(Mutations.of(DRAFT, facts)).extracting(Mutations.Mutant::kind).doesNotContain("wrong-amount", "wrong-date");
    }
}
