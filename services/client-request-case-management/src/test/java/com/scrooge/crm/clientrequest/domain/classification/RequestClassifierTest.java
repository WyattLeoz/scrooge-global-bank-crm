package com.scrooge.crm.clientrequest.domain.classification;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.infrastructure.classification.MeteredBedrock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

class RequestClassifierTest {

    /** Answers in order; a null entry throws as a provider failure would. */
    private static final class ScriptedModel implements LanguageModelPort {
        private final Deque<String> answers;
        int calls;

        ScriptedModel(String... answers) {
            this.answers = new ArrayDeque<>();
            for (String answer : answers) {
                this.answers.add(answer == null ? "\u0000" : answer);
            }
        }

        @Override
        public boolean isEnabled() {
            return true;
        }

        @Override
        public String modelId() {
            return "test-model";
        }

        @Override
        public String complete(String systemPrompt, String userMessage, int maxTokens, double temperature) {
            calls++;
            String next = answers.poll();
            if (next == null || next.equals("\u0000")) {
                throw new IllegalStateException("provider down");
            }
            return next;
        }
    }

    @Test
    void usesAValidModelAnswer() {
        ScriptedModel model = new ScriptedModel("{\"category\":\"TRANSACTION_DISPUTE\",\"confidence\":0.91,\"reason\":\"Unrecognised charge\"}");

        Classification result = new RequestClassifier(model, 0.6).classify("Charge", "I don't recognise this charge");

        assertThat(result).isEqualTo(new Classification(RequestCategory.TRANSACTION_DISPUTE, 0.91, "Unrecognised charge", "test-model", false));
    }

    @Test
    void acceptsJsonWrappedInACodeFenceOrProse() {
        ScriptedModel model = new ScriptedModel("Sure!\n```json\n{\"category\": \"personal_details_change\", \"confidence\": 0.8}\n```");

        Classification result = new RequestClassifier(model, 0.6).classify("Address", "New address");

        assertThat(result.category()).isEqualTo(RequestCategory.PERSONAL_DETAILS_CHANGE);
        assertThat(result.needsReview()).isFalse();
    }

    @Test
    void marksALowConfidenceAnswerForReview() {
        ScriptedModel model = new ScriptedModel("{\"category\":\"GENERAL_ENQUIRY\",\"confidence\":0.3}");

        assertThat(new RequestClassifier(model, 0.6).classify("Hi", "Question").needsReview()).isTrue();
    }

    @Test
    void retriesOnceThenFallsBackToKeywordsForUnusableAnswers() {
        ScriptedModel model = new ScriptedModel("{\"category\":\"ACCOUNT_OPENING\",\"confidence\":0.9}", "not json at all");

        Classification result = new RequestClassifier(model, 0.6).classify("Dispute", "This transaction is unauthorised");

        assertThat(model.calls).isEqualTo(2);
        assertThat(result.classifiedBy()).isEqualTo(Classification.KEYWORD_RULES);
        assertThat(result.category()).isEqualTo(RequestCategory.TRANSACTION_DISPUTE);
        assertThat(result.needsReview()).isTrue();
    }

    @Test
    void rejectsOutOfRangeConfidence() {
        RequestClassifier classifier = new RequestClassifier(new ScriptedModel(), 0.6);

        assertThat(classifier.parse("{\"category\":\"GENERAL_ENQUIRY\",\"confidence\":1.5}")).isEmpty();
        assertThat(classifier.parse("{\"category\":\"GENERAL_ENQUIRY\",\"confidence\":\"high\"}")).isEmpty();
        assertThat(classifier.parse("{\"confidence\":0.5}")).isEmpty();
    }

    @Test
    void aProviderFailureFallsBackWithoutRetrying() {
        ScriptedModel model = new ScriptedModel((String) null);

        Classification result = new RequestClassifier(model, 0.6).classify("Moving", "I have moved to a new address");

        assertThat(model.calls).isEqualTo(1);
        assertThat(result.category()).isEqualTo(RequestCategory.PERSONAL_DETAILS_CHANGE);
        assertThat(result.classifiedBy()).isEqualTo(Classification.KEYWORD_RULES);
    }

    @Test
    void noModelMeansKeywordRules() {
        LanguageModelPort disabled = new LanguageModelPort() {
            public boolean isEnabled() {
                return false;
            }

            public String modelId() {
                return "none";
            }

            public String complete(String s, String u, int maxTokens, double temperature) {
                throw new AssertionError("must not be called");
            }
        };

        assertThat(new RequestClassifier(disabled, 0.6).classify("Opening hours?", "When is the branch open?").category())
            .isEqualTo(RequestCategory.GENERAL_ENQUIRY);
    }

    @Test
    void theEmailIsDelimitedAndShortened() {
        String message = RequestClassifier.userMessage("Subject", "x".repeat(RequestClassifier.MAX_BODY_CHARS + 100));

        assertThat(message).startsWith("<email>\nSubject: Subject").endsWith("[email shortened]\n</email>");
    }

    @Test
    void keywordRulesCoverTheThreeCategories() {
        List.of(
            List.of("Change of address", "I have moved house, please update my address", RequestCategory.PERSONAL_DETAILS_CHANGE),
            List.of("Charged twice", "I was charged twice by a merchant and want a refund", RequestCategory.TRANSACTION_DISPUTE),
            List.of("Branch hours", "What time does the branch open on Saturday?", RequestCategory.GENERAL_ENQUIRY)
        ).forEach(example -> assertThat(KeywordClassifier.classify((String) example.get(0), (String) example.get(1)).category())
            .as(example.get(0).toString()).isEqualTo(example.get(2)));
    }

    @Test
    void eachModelCallWritesOneMetricLineWithItsOutcome() {
        MeteredBedrock bedrock = new MeteredBedrock().answers("I think it is an enquiry",
            "{\"category\": \"GENERAL_ENQUIRY\", \"confidence\": 0.9, \"reason\": \"asks about hours\"}");
        new RequestClassifier(bedrock.model(), 0.6).classify("Opening hours", "When are you open?");
        assertThat(bedrock.outcomes("classification")).containsExactly("blocked", "ok");

        MeteredBedrock slow = new MeteredBedrock().fails(MeteredBedrock.timeout());
        assertThat(new RequestClassifier(slow.model(), 0.6).classify("Opening hours", "When are you open?").classifiedBy())
            .isEqualTo(Classification.KEYWORD_RULES);
        assertThat(slow.outcomes("classification")).containsExactly("timeout");

        MeteredBedrock busy = new MeteredBedrock().fails(MeteredBedrock.throttled());
        new RequestClassifier(busy.model(), 0.6).classify("Opening hours", "When are you open?");
        assertThat(busy.outcomes("classification")).containsExactly("throttled");
    }
}
