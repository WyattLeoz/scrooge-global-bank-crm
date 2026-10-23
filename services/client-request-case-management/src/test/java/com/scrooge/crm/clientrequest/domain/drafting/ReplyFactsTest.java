package com.scrooge.crm.clientrequest.domain.drafting;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.context.Observation;
import com.scrooge.crm.clientrequest.domain.context.Observation.Kind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Found with real Bedrock drafts: an address change reply mentioned the client's unrelated duplicate charge. */
class ReplyFactsTest {

    final UUID withdrawal = UUID.randomUUID();
    final UUID duplicateA = UUID.randomUUID();
    final UUID duplicateB = UUID.randomUUID();
    final Observation mentioned = new Observation(Kind.AMOUNT_MENTIONED, "S$2,450.00 ... matches 1 transaction", List.of(withdrawal));
    final Observation unrelatedDuplicate = new Observation(Kind.POSSIBLE_DUPLICATE, "S$89.90 was charged twice", List.of(duplicateA, duplicateB));
    final Observation duplicateOfMentioned = new Observation(Kind.POSSIBLE_DUPLICATE, "S$2,450.00 was charged twice", List.of(withdrawal, duplicateA));

    @Test
    void anotherKindOfRequestKeepsOnlyAmountsTheClientWroteAbout() {
        assertThat(ReplyFacts.relevantTo(RequestCategory.PERSONAL_DETAILS_CHANGE, List.of(unrelatedDuplicate))).isEmpty();
        assertThat(ReplyFacts.relevantTo(RequestCategory.GENERAL_ENQUIRY, List.of(mentioned, unrelatedDuplicate))).containsExactly(mentioned);
    }

    @Test
    void aDisputeKeepsFindingsOnTheTransactionsTheClientNamed() {
        assertThat(ReplyFacts.relevantTo(RequestCategory.TRANSACTION_DISPUTE, List.of(mentioned, unrelatedDuplicate, duplicateOfMentioned)))
            .containsExactly(mentioned, duplicateOfMentioned);
    }

    @Test
    void aDisputeNamingNoAmountKeepsEveryFinding() {
        assertThat(ReplyFacts.relevantTo(RequestCategory.TRANSACTION_DISPUTE, List.of(unrelatedDuplicate))).containsExactly(unrelatedDuplicate);
    }

    @Test
    void plainWordingTakesAnAnsweredItemOffWhatTheDraftAsksFor() {
        assertThat(ReplyFacts.answeredBy(RequirementCode.DISPUTE_REASON, "eh why i kena charge two times 89.9 ah")).isTrue();
        assertThat(ReplyFacts.answeredBy(RequirementCode.DISPUTE_REASON, "You took S$89.90 from me TWICE for one order")).isTrue();
        assertThat(ReplyFacts.answeredBy(RequirementCode.DISPUTE_REASON,
            "My S$156.40 payment showed as failed a few days ago but the money still left my account.")).isTrue();
        assertThat(ReplyFacts.answeredBy(RequirementCode.CARD_STATUS, "i didnt make it. my card still with me")).isTrue();
        // Found by the reworded emails of round 3, where the model then asked anyway.
        assertThat(ReplyFacts.answeredBy(RequirementCode.CARD_STATUS, "My card remains in my possession; however")).isTrue();
        assertThat(ReplyFacts.answeredBy(RequirementCode.CARD_STATUS, "i didnt make it leh. card still w me")).isTrue();
        assertThat(ReplyFacts.answeredBy(RequirementCode.DISPUTE_REASON, "There is a S$45.00 transaction I want to ask about.")).isFalse();
        assertThat(ReplyFacts.answeredBy(RequirementCode.CARD_STATUS, "Please check the transaction on my card.")).isFalse();
        assertThat(ReplyFacts.answeredBy(RequirementCode.STATEMENT, "I was charged twice")).isFalse();
    }

    /** Wrongly taking an item off the list would stop the draft asking for something the case needs. */
    @Test
    void everyEvalEmailThatGivesAnItemIsCaughtAndNoneThatLacksItIs() throws IOException {
        JsonNode cases = JsonMapper.builder().build()
            .readTree(Files.readString(Path.of("src/test/resources/evals/reply-drafts.json"))).path("cases");
        for (JsonNode evalCase : cases) {
            String email = evalCase.path("email").asString();
            for (RequirementCode code : List.of(RequirementCode.DISPUTE_REASON, RequirementCode.CARD_STATUS)) {
                if (lists(evalCase.path("mustNotAsk"), code)) {
                    assertThat(ReplyFacts.answeredBy(code, email)).as("%s gives %s", evalCase.path("id").asString(), code).isTrue();
                }
                if (lists(evalCase.path("mustAsk"), code)) {
                    assertThat(ReplyFacts.answeredBy(code, email)).as("%s lacks %s", evalCase.path("id").asString(), code).isFalse();
                }
            }
        }
    }

    private static boolean lists(JsonNode codes, RequirementCode code) {
        for (JsonNode item : codes) {
            if (code.name().equals(item.asString())) {
                return true;
            }
        }
        return false;
    }
}
