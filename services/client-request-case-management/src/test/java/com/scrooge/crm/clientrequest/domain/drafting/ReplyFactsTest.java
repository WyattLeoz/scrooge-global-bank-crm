package com.scrooge.crm.clientrequest.domain.drafting;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.context.Observation;
import com.scrooge.crm.clientrequest.domain.context.Observation.Kind;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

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
}
