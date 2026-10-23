package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import static com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParserTest.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.client.ClientLifecycle;
import com.scrooge.crm.engagementoutreach.domain.client.ClientProfileSnapshot;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.client.SnapshotSource;
import com.scrooge.crm.engagementoutreach.domain.client.VerificationStatus;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementResult;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import com.scrooge.crm.engagementoutreach.domain.engagement.TransitionReason;
import com.scrooge.crm.engagementoutreach.domain.time.BusinessCalendar;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Every operator for every field type, at its boundaries. */
class CriteriaEvaluatorTest {

    /** Age 40, 24 months a client, QUIET, Savings only, 1 account, SGD 10K-50K, 7 months since contact, converted to savings. */
    private static final ClientAttributes CLIENT = new ClientAttributes(40, 24, EngagementState.QUIET, Set.of("Savings"),
            1, DepositBand.SGD_10K_50K, 7, Set.of(Product.SAVINGS_ACCOUNT));

    private static boolean matches(String condition) {
        return CriteriaEvaluator.matches(CriteriaParser.parse(json("{'all':[" + condition + "]}")), CLIENT);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "{'field':'ageYears','op':'gte','value':40}                          | true",
            "{'field':'ageYears','op':'gte','value':41}                          | false",
            "{'field':'ageYears','op':'lte','value':40}                          | true",
            "{'field':'ageYears','op':'lte','value':39}                          | false",
            "{'field':'ageYears','op':'between','value':[40,65]}                 | true",
            "{'field':'ageYears','op':'between','value':[25,40]}                 | true",
            "{'field':'ageYears','op':'between','value':[41,65]}                 | false",
            "{'field':'ageYears','op':'between','value':[25,39]}                 | false",
            "{'field':'tenureMonths','op':'gte','value':24}                      | true",
            "{'field':'tenureMonths','op':'between','value':[25,36]}             | false",
            "{'field':'activeAccountCount','op':'gte','value':2}                 | false",
            "{'field':'activeAccountCount','op':'lte','value':1}                 | true",
            "{'field':'monthsSinceLastContact','op':'gte','value':6}             | true",
            "{'field':'monthsSinceLastContact','op':'lte','value':6}             | false",
            "{'field':'depositBand','op':'gte','value':'SGD_10K_50K'}            | true",
            "{'field':'depositBand','op':'gte','value':'SGD_50K_PLUS'}           | false",
            "{'field':'depositBand','op':'lte','value':'SGD_10K_50K'}            | true",
            "{'field':'depositBand','op':'lte','value':'BELOW_10K'}              | false",
            "{'field':'depositBand','op':'eq','value':'SGD_10K_50K'}             | true",
            "{'field':'depositBand','op':'eq','value':'BELOW_10K'}               | false",
            "{'field':'engagementState','op':'in','value':['ACTIVE','QUIET']}    | true",
            "{'field':'engagementState','op':'in','value':['DORMANT']}           | false",
            "{'field':'engagementState','op':'notIn','value':['DORMANT']}        | true",
            "{'field':'engagementState','op':'notIn','value':['QUIET']}          | false",
            "{'field':'accountTypes','op':'includes','value':'Savings'}          | true",
            "{'field':'accountTypes','op':'includes','value':'Checking'}         | false",
            "{'field':'accountTypes','op':'excludes','value':'Business'}         | true",
            "{'field':'accountTypes','op':'excludes','value':'Savings'}          | false",
            "{'field':'convertedProducts','op':'includes','value':'SAVINGS_ACCOUNT'} | true",
            "{'field':'convertedProducts','op':'excludes','value':'SAVINGS_ACCOUNT'} | false",
            "{'field':'convertedProducts','op':'excludes','value':'FIXED_DEPOSIT'}   | true",
    })
    void everyOperatorForEveryFieldType(String condition, boolean expected) {
        assertThat(matches(condition)).isEqualTo(expected);
    }

    @Test
    void allConditionsMustHoldAndTheFirstFailureIsReported() {
        CriteriaSpec spec = CriteriaParser.parse(json("{'all':["
                + "{'field':'ageYears','op':'gte','value':25},"
                + "{'field':'accountTypes','op':'includes','value':'Checking'},"
                + "{'field':'engagementState','op':'in','value':['DORMANT']}]}"));

        assertThat(CriteriaEvaluator.matches(spec, CLIENT)).isFalse();
        assertThat(CriteriaEvaluator.firstFailingCondition(spec, CLIENT))
                .contains(new Condition.Contains(CriteriaField.ACCOUNT_TYPES, Operator.INCLUDES, "Checking"));
    }

    @Test
    void noFailingConditionWhenAllHold() {
        CriteriaSpec spec = CriteriaParser.parse(json("{'all':[{'field':'ageYears','op':'gte','value':25}]}"));

        assertThat(CriteriaEvaluator.firstFailingCondition(spec, CLIENT)).isEmpty();
    }

    @Test
    void productFitReturnsEveryMatchingRuleInOrder() {
        List<ProductFitRule> rules = CriteriaParser.parseProductFit(json("["
                + "{'label':'Client for 2+ years','condition':{'field':'tenureMonths','op':'gte','value':24}},"
                + "{'label':'Opened with SGD 50,000+','condition':{'field':'depositBand','op':'gte','value':'SGD_50K_PLUS'}},"
                + "{'label':'Already saves with us','condition':{'field':'accountTypes','op':'includes','value':'Savings'}}]"));

        assertThat(CriteriaEvaluator.matchingProductFit(rules, CLIENT)).extracting(ProductFitRule::label)
                .containsExactly("Client for 2+ years", "Already saves with us");
    }

    @Test
    void conditionsDescribeThemselves() {
        CriteriaSpec spec = CriteriaParser.parse(json("{'all':["
                + "{'field':'ageYears','op':'between','value':[25,65]},"
                + "{'field':'tenureMonths','op':'gte','value':12},"
                + "{'field':'activeAccountCount','op':'lte','value':3},"
                + "{'field':'monthsSinceLastContact','op':'gte','value':6},"
                + "{'field':'depositBand','op':'gte','value':'SGD_10K_50K'},"
                + "{'field':'depositBand','op':'eq','value':'BELOW_10K'},"
                + "{'field':'depositBand','op':'lte','value':'SGD_10K_50K'},"
                + "{'field':'engagementState','op':'in','value':['QUIET','ACTIVE']},"
                + "{'field':'engagementState','op':'notIn','value':['DORMANT']},"
                + "{'field':'accountTypes','op':'includes','value':'Savings'},"
                + "{'field':'accountTypes','op':'excludes','value':'Business'},"
                + "{'field':'convertedProducts','op':'includes','value':'SAVINGS_ACCOUNT'},"
                + "{'field':'convertedProducts','op':'excludes','value':'FIXED_DEPOSIT'}]}"));

        assertThat(spec.describe()).containsExactly(
                "Age 25 to 65",
                "Months as a client at least 12",
                "Active accounts at most 3",
                "Months since last contact at least 6",
                "Deposit band at least SGD_10K_50K",
                "Deposit band is BELOW_10K",
                "Deposit band at most SGD_10K_50K",
                "Engagement is ACTIVE, QUIET",
                "Engagement is not DORMANT",
                "Has a Savings account",
                "Has no Business account",
                "Converted to SAVINGS_ACCOUNT",
                "Not yet converted to FIXED_DEPOSIT");
    }

    @Test
    void aRangeMustNotBeInverted() {
        assertThatThrownBy(() -> new Condition.Range(CriteriaField.AGE_YEARS, Operator.BETWEEN, 65, 25))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Nested
    class Attributes {

        private static final ZoneId SGT = ZoneId.of("Asia/Singapore");
        private static final BusinessCalendar CALENDAR = new BusinessCalendar(Clock.systemUTC(), SGT);
        /** 13 Oct 2026, 10:00 SGT. */
        private static final Instant NOW = Instant.parse("2026-10-13T02:00:00Z");

        private static ClientProfileSnapshot snapshot(LocalDate dateOfBirth, LocalDate relationshipStart, String deposit) {
            return new ClientProfileSnapshot(UUID.randomUUID(), "sg", "agent", "Tan Wei Ling", dateOfBirth,
                    relationshipStart, ClientLifecycle.ACTIVE, VerificationStatus.APPROVED, List.of("Savings", "Checking"),
                    2, new BigDecimal(deposit), SnapshotSource.DEMO_SEED, NOW);
        }

        private static EngagementResult engagement(EngagementState state, Instant lastActivity) {
            return new EngagementResult(state, null, lastActivity, lastActivity, lastActivity, 0, null,
                    TransitionReason.CONTACT_REACHED, "test");
        }

        @Test
        void areComputedFromSnapshotEngagementAndConversionsInSgt() {
            ClientAttributes attributes = ClientAttributes.of(
                    snapshot(LocalDate.of(1988, 5, 14), LocalDate.of(2017, 2, 1), "62000"),
                    engagement(EngagementState.QUIET, Instant.parse("2026-02-11T03:20:00Z")),
                    Set.of(Product.SAVINGS_ACCOUNT), CALENDAR, NOW);

            assertThat(attributes).isEqualTo(new ClientAttributes(38, 116, EngagementState.QUIET,
                    Set.of("Savings", "Checking"), 2, DepositBand.SGD_50K_PLUS, 8, Set.of(Product.SAVINGS_ACCOUNT)));
        }

        @ParameterizedTest(name = "born {0} -> {1}")
        @CsvSource({"1988-10-13, 38", "1988-10-14, 37", "2008-10-13, 18"})
        void ageTurnsOnTheBirthdayInSgt(LocalDate dateOfBirth, int age) {
            ClientAttributes attributes = ClientAttributes.of(snapshot(dateOfBirth, LocalDate.of(2020, 1, 1), "0"),
                    engagement(EngagementState.ACTIVE, NOW), Set.of(), CALENDAR, NOW);

            assertThat(attributes.ageYears()).isEqualTo(age);
        }

        @Test
        void eachAccessorServesOnlyItsKindOfField() {
            assertThatThrownBy(() -> CLIENT.number(CriteriaField.ENGAGEMENT_STATE)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> CLIENT.value(CriteriaField.AGE_YEARS)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> CLIENT.values(CriteriaField.AGE_YEARS)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
