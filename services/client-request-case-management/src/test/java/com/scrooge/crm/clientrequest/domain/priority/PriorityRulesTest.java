package com.scrooge.crm.clientrequest.domain.priority;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.clientrequest.domain.CaseMessage;
import com.scrooge.crm.clientrequest.domain.CaseStatus;
import com.scrooge.crm.clientrequest.domain.CaseValidationException;
import com.scrooge.crm.clientrequest.domain.Classification;
import com.scrooge.crm.clientrequest.domain.MailMessage;
import com.scrooge.crm.clientrequest.domain.RequestCase;
import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.priority.PriorityRule.Conditions;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PriorityRulesTest {

    private static final Instant OPENED = Instant.parse("2026-10-01T09:00:00Z");

    @Test
    void aCaseTakesTheNumberOfTheFirstRuleItMatchesAndSaysWhy() {
        List<PriorityRule> rules = List.of(
            rule("Stolen cards", when(Set.of(RequestCategory.TRANSACTION_DISPUTE), null, List.of("stolen", "lost card"), null, null)),
            rule("Disputes", when(Set.of(RequestCategory.TRANSACTION_DISPUTE), null, null, null, null)));
        RequestCase stolen = emailed(RequestCategory.TRANSACTION_DISPUTE, "My card was STOLEN yesterday");
        RequestCase charged = emailed(RequestCategory.TRANSACTION_DISPUTE, "Charged twice for coffee");

        PriorityMatch first = PriorityRules.rank(rules, facts(stolen, null, OPENED)).orElseThrow();
        assertThat(first.rank()).isEqualTo(1);
        assertThat(first.rule()).isEqualTo("Stolen cards");
        assertThat(first.because()).containsExactly("category is Transaction dispute", "the email mentions \"stolen\"");
        assertThat(PriorityRules.rank(rules, facts(charged, null, OPENED)).orElseThrow().rank()).isEqualTo(2);
        assertThat(PriorityRules.rank(rules, facts(emailed(RequestCategory.GENERAL_ENQUIRY, "Opening hours?"), null, OPENED))).isEmpty();
    }

    @Test
    void theSameCaseAtTheSameTimeAlwaysGetsTheSamePriority() {
        RequestCase c = emailed(RequestCategory.TRANSACTION_DISPUTE, "Fraud on my account of $2,500.00");
        CaseFacts facts = facts(c, inbound(OPENED), OPENED.plus(Duration.ofHours(30)));
        PriorityMatch once = PriorityRules.rank(PriorityRules.DEFAULT, facts).orElseThrow();
        for (int i = 0; i < 5; i++) {
            assertThat(PriorityRules.rank(PriorityRules.DEFAULT, facts)).contains(once);
        }
    }

    @Test
    void wordsMatchWholeWordsInTheSubjectRequestOrClientsLatestEmail() {
        PriorityRule lost = rule("Lost", when(null, null, List.of("lost card"), null, null));
        assertThat(lost.match(facts(emailed(RequestCategory.TRANSACTION_DISPUTE, "I have a lostcard"), null, OPENED))).isEmpty();
        RequestCase c = emailed(RequestCategory.TRANSACTION_DISPUTE, "Question about a charge");
        assertThat(lost.match(facts(c, null, OPENED))).isEmpty();
        assertThat(lost.match(facts(c, inbound(OPENED, "Update: it was a Lost card!"), OPENED))).isPresent();
    }

    @Test
    void timeConditionsCountFromTheRightMoment() {
        RequestCase c = emailed(RequestCategory.GENERAL_ENQUIRY, "Opening hours?");
        PriorityRule waiting = rule("Waiting", new Conditions(null, null, null, 24, null, null, null, null, null));
        Instant wrote = OPENED.plus(Duration.ofHours(1));
        assertThat(waiting.match(facts(c, inbound(wrote), wrote.plus(Duration.ofHours(23))))).isEmpty();
        assertThat(waiting.match(facts(c, inbound(wrote), wrote.plus(Duration.ofHours(30)))).orElseThrow())
            .containsExactly("the client has waited 30 hours for a reply");
        // Once the agent has replied, the client is not waiting.
        assertThat(waiting.match(facts(c, outbound(wrote.plus(Duration.ofHours(2))), wrote.plus(Duration.ofHours(30))))).isEmpty();

        PriorityRule stale = rule("Stale", new Conditions(null, EnumSet.of(CaseStatus.NEW), null, null, 2, null, null, null, null));
        assertThat(stale.match(facts(c, null, OPENED.plus(Duration.ofDays(1))))).isEmpty();
        assertThat(stale.match(facts(c, null, OPENED.plus(Duration.ofDays(3)))).orElseThrow()).containsExactly("status is New", "open for 3 days");
    }

    @Test
    void amountsFlagsAndUnconfirmedCategoriesAreChecked() {
        RequestCase big = emailed(RequestCategory.TRANSACTION_DISPUTE, "Charged S$1,250.00 and $20");
        PriorityRule large = rule("Large", new Conditions(null, null, null, null, null, null, new BigDecimal("1000"), null, null));
        assertThat(large.match(facts(big, null, OPENED)).orElseThrow()).containsExactly("the email mentions S$1,250.00");
        assertThat(large.match(facts(emailed(RequestCategory.TRANSACTION_DISPUTE, "Charged $20"), null, OPENED))).isEmpty();

        PriorityRule flagged = rule("Flagged", new Conditions(null, null, null, null, null, null, null, null, true));
        assertThat(flagged.match(new CaseFacts(big, null, true, OPENED))).isPresent();
        assertThat(flagged.match(new CaseFacts(big, null, false, OPENED))).isEmpty();

        PriorityRule unsure = rule("Unsure", new Conditions(null, null, null, null, null, null, null, true, null));
        assertThat(unsure.match(facts(big, null, OPENED))).isPresent();
        big.confirmCategory(OPENED);
        assertThat(unsure.match(facts(big, null, OPENED))).isEmpty();
    }

    @Test
    void closedCasesHaveNoPriority() {
        RequestCase c = emailed(RequestCategory.TRANSACTION_DISPUTE, "stolen");
        c.moveTo(CaseStatus.COMPLETED, OPENED);
        assertThat(PriorityRules.rank(PriorityRules.DEFAULT, facts(c, null, OPENED))).isEmpty();
    }

    @Test
    void rulesWithoutAConditionOrWithOutOfRangeValuesAreRefused() {
        assertThatThrownBy(() -> PriorityRules.validate(List.of(rule("Nothing", new Conditions(null, null, null, null, null, null, null, null, null)))))
            .isInstanceOf(CaseValidationException.class).hasMessageContaining("Rule 1").hasMessageContaining("at least one condition");
        assertThatThrownBy(() -> PriorityRules.validate(List.of(rule(" ", when(null, null, List.of("x"), null, null)))))
            .hasMessageContaining("name");
        assertThatThrownBy(() -> PriorityRules.validate(List.of(rule("Done", when(null, EnumSet.of(CaseStatus.COMPLETED), null, null, null)))))
            .hasMessageContaining("closed cases");
        assertThatThrownBy(() -> PriorityRules.validate(List.of(rule("Wait", new Conditions(null, null, null, 0, null, null, null, null, null)))))
            .hasMessageContaining("hours");
        assertThatThrownBy(() -> PriorityRules.validate(java.util.Collections.nCopies(21, rule("x", when(null, null, List.of("x"), null, null)))))
            .hasMessageContaining("At most 20");
        assertThat(PriorityRules.validate(List.of(rule("  Lost ", when(null, null, List.of(" stolen ", "", "stolen"), null, null)))))
            .containsExactly(rule("Lost", when(null, null, List.of("stolen"), null, null)));
    }

    @Test
    void aDeadlineRuleCatchesCasesDueSoonAndOverdue() {
        RequestCase c = emailed(RequestCategory.TRANSACTION_DISPUTE, "Charged twice"); // due 3 working days later: 6 Oct 09:00Z
        PriorityRule soon = rule("Due soon", new Conditions(null, null, null, null, null, null, null, null, null, 24));
        PriorityRule overdue = rule("Overdue", new Conditions(null, null, null, null, null, null, null, null, null, 0));

        assertThat(soon.match(facts(c, null, Instant.parse("2026-10-05T08:00:00Z")))).isEmpty();
        assertThat(soon.match(facts(c, null, Instant.parse("2026-10-05T10:00:00Z")))).contains(List.of("due in 23 hours"));
        assertThat(overdue.match(facts(c, null, Instant.parse("2026-10-06T08:30:00Z")))).isEmpty();
        assertThat(overdue.match(facts(c, null, Instant.parse("2026-10-06T12:00:00Z")))).contains(List.of("overdue by 3 hours"));
        assertThat(soon.match(facts(c, null, Instant.parse("2026-10-06T12:00:00Z")))).isPresent();
        assertThatThrownBy(() -> PriorityRules.validate(List.of(rule("Late", new Conditions(null, null, null, null, null, null, null, null,
            null, -1))))).hasMessageContaining("hours until due");
    }

    @Test
    void savedRulesLeaveOutTheDeadlineConditionWhenUnusedSoThePreviousReleaseCanReadThem() {
        String json = PriorityService.JSON.writeValueAsString(List.of(rule("Waiting", when(null, null, null, 24, null))));
        assertThat(json).doesNotContain("dueWithinHours");
        String withDeadline = PriorityService.JSON.writeValueAsString(List.of(rule("Late",
            new Conditions(null, null, null, null, null, null, null, null, null, 0))));
        assertThat(PriorityService.parse(withDeadline).getFirst().when().dueWithinHours()).isZero();
    }

    @Test
    void theDefaultRulesAreValidAndSurviveBeingSavedAsJson() {
        assertThat(PriorityRules.validate(PriorityRules.DEFAULT)).isEqualTo(PriorityRules.DEFAULT);
        String json = PriorityService.JSON.writeValueAsString(PriorityRules.DEFAULT);
        assertThat(PriorityService.parse(json)).isEqualTo(PriorityRules.DEFAULT);
    }

    private static PriorityRule rule(String name, Conditions when) {
        return new PriorityRule(name, when);
    }

    private static Conditions when(Set<RequestCategory> categories, Set<CaseStatus> statuses, List<String> words, Integer waitingHours,
                                   Integer openDays) {
        return new Conditions(categories == null ? null : EnumSet.copyOf(categories), statuses, words, waitingHours, openDays, null, null, null, null);
    }

    private static CaseFacts facts(RequestCase c, CaseMessage latest, Instant now) {
        return new CaseFacts(c, latest, false, now);
    }

    private static RequestCase emailed(RequestCategory category, String body) {
        return RequestCase.fromEmail("CASE-2026-1", "Lim Mei Ling", "CLI-1", "mei@example.com", "About my account", body, "gm-1", "t-1",
            OPENED, new Classification(category, 0.5, "", "test-model", true), java.util.UUID.randomUUID(), OPENED);
    }

    private static CaseMessage inbound(Instant at) {
        return inbound(at, "Any news?");
    }

    private static CaseMessage inbound(Instant at, String body) {
        return CaseMessage.inbound(UUID.randomUUID(), new MailMessage("gm-" + at, "t-1", null, "mei@example.com", "Lim Mei Ling",
            "agent@bank.example", "Re: About my account", body, at, List.of()));
    }

    private static CaseMessage outbound(Instant at) {
        return CaseMessage.outbound(UUID.randomUUID(), "out-" + at, "agent@bank.example", "mei@example.com", "Re: About my account",
            "We are looking into it.", at, "agent-1");
    }
}
