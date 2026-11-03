package com.scrooge.crm.clientrequest.domain.priority;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.DependencyUnavailableException;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.infrastructure.classification.MeteredBedrock;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

class PriorityRuleDrafterTest {

    /** A model that gives the scripted answers in turn and records what it was asked. */
    static final class Scripted implements LanguageModelPort {
        final Deque<String> answers;
        final List<String> asked = new ArrayList<>();
        boolean enabled = true;

        Scripted(String... answers) {
            this.answers = new ArrayDeque<>(List.of(answers));
        }

        @Override
        public boolean isEnabled() {
            return enabled;
        }

        @Override
        public String modelId() {
            return "test-model";
        }

        @Override
        public String complete(String systemPrompt, String userMessage, int maxTokens, double temperature) {
            asked.add(userMessage);
            return answers.removeFirst();
        }
    }

    private static final String GOOD = """
        Here you go:
        {"rules": [
          {"name": "Stolen or lost cards", "when": {"categories": ["TRANSACTION_DISPUTE"], "words": ["stolen", "lost card"]}},
          {"name": "Waiting over a day", "when": {"clientWaitingHours": 24}}
        ], "notes": ""}""";

    @Test
    void theAgentsWordsBecomeCheckedRulesAndTheirCurrentRulesAreGivenAsContext() {
        Scripted model = new Scripted(GOOD);
        PriorityRuleDrafter.Draft draft = new PriorityRuleDrafter(model).draft("stolen cards first, then anyone waiting a day",
            PriorityRules.DEFAULT);

        assertThat(draft.rules()).extracting(PriorityRule::name).containsExactly("Stolen or lost cards", "Waiting over a day");
        assertThat(draft.rules().getFirst().when().categories()).containsExactly(RequestCategory.TRANSACTION_DISPUTE);
        assertThat(model.asked.getFirst()).contains("<request>\nstolen cards first, then anyone waiting a day\n</request>")
            .contains("Card lost, stolen or not recognised");
    }

    @Test
    void anAnswerThatIsNotValidRulesIsSentBackOnceWithTheProblem() {
        Scripted model = new Scripted("""
            {"rules": [{"name": "VIPs", "when": {"clientIsVip": true}}]}""", GOOD);
        assertThat(new PriorityRuleDrafter(model).draft("VIPs first", List.of()).rules()).hasSize(2);
        assertThat(model.asked.get(1)).contains("Your last answer could not be used");

        Scripted twiceBad = new Scripted("""
            {"rules": [{"name": "Everything", "when": {}}]}""", "not json");
        assertThatThrownBy(() -> new PriorityRuleDrafter(twiceBad).draft("everything", List.of()))
            .isInstanceOf(CaseValidationException.class).hasMessageContaining("could not be used");
    }

    @Test
    void aRuleForEverythingElseIsLeftOutInsteadOfSinkingTheDraft() {
        Scripted model = new Scripted("""
            {"rules": [
              {"name": "Fraud and stolen cards", "when": {"words": ["fraud", "stolen"]}},
              {"name": "Everything else", "when": {}},
              {"name": "Disputes over $2000", "when": {"categories": ["TRANSACTION_DISPUTE"], "amountAtLeast": 2000}}
            ], "notes": "Days open is counted from when the case was opened."}""");
        PriorityRuleDrafter.Draft draft = new PriorityRuleDrafter(model).draft("fraud first, then big disputes", List.of());

        assertThat(draft.rules()).extracting(PriorityRule::name).containsExactly("Fraud and stolen cards", "Disputes over $2000");
        assertThat(draft.notes()).isEqualTo("Days open is counted from when the case was opened. "
            + "Left out \"Everything else\": cases that match no rule already come last.");
        assertThat(model.asked).hasSize(1);
    }

    @Test
    void withNoModelOrNoRequestNothingIsAsked() {
        Scripted off = new Scripted();
        off.enabled = false;
        assertThatThrownBy(() -> new PriorityRuleDrafter(off).draft("stolen first", List.of())).hasMessageContaining("Add rules by hand");
        Scripted on = new Scripted();
        assertThatThrownBy(() -> new PriorityRuleDrafter(on).draft("   ", List.of())).hasMessageContaining("Describe");
        assertThat(on.asked).isEmpty();
    }

    @Test
    void eachModelCallWritesOneMetricLineWithItsOutcome() {
        MeteredBedrock bedrock = new MeteredBedrock().answers("not json", GOOD);
        new PriorityRuleDrafter(bedrock.model()).draft("stolen cards first", List.of());
        assertThat(bedrock.outcomes("priority-rules")).containsExactly("blocked", "ok");

        MeteredBedrock down = new MeteredBedrock().fails(MeteredBedrock.unavailable());
        assertThatThrownBy(() -> new PriorityRuleDrafter(down.model()).draft("stolen cards first", List.of()))
            .isInstanceOf(DependencyUnavailableException.class);
        assertThat(down.outcomes("priority-rules")).containsExactly("fallback");
    }
}
