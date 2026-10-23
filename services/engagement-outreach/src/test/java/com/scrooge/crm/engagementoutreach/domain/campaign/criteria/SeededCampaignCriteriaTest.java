package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import static com.scrooge.crm.engagementoutreach.domain.campaign.criteria.CriteriaParserTest.json;
import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.engagementoutreach.domain.campaign.Product;
import com.scrooge.crm.engagementoutreach.domain.client.DepositBand;
import com.scrooge.crm.engagementoutreach.domain.engagement.EngagementState;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The five campaigns of spec §8.2, written in the criteria language, against sample clients. */
class SeededCampaignCriteriaTest {

    static final String FD_PROMO = """
            {'all':[
              {'field':'ageYears','op':'gte','value':25},
              {'field':'accountTypes','op':'includes','value':'Savings'},
              {'field':'depositBand','op':'gte','value':'SGD_10K_50K'},
              {'field':'engagementState','op':'in','value':['ACTIVE','QUIET']},
              {'field':'convertedProducts','op':'excludes','value':'FIXED_DEPOSIT'}]}""";
    static final String FD_PROMO_FIT = """
            [{'label':'Opened with SGD 50,000+','condition':{'field':'depositBand','op':'gte','value':'SGD_50K_PLUS'}},
             {'label':'Client for 3+ years','condition':{'field':'tenureMonths','op':'gte','value':36}}]""";
    static final String BUSINESS_CROSS_SELL = """
            {'all':[
              {'field':'ageYears','op':'between','value':[25,65]},
              {'field':'accountTypes','op':'includes','value':'Checking'},
              {'field':'accountTypes','op':'excludes','value':'Business'},
              {'field':'tenureMonths','op':'gte','value':12}]}""";
    static final String BUSINESS_CROSS_SELL_FIT = """
            [{'label':'Holds 2+ accounts','condition':{'field':'activeAccountCount','op':'gte','value':2}}]""";
    static final String REACTIVATION = """
            {'all':[{'field':'engagementState','op':'in','value':['QUIET','DORMANT']}]}""";
    static final String SAVINGS_BOOSTER = """
            {'all':[{'field':'ageYears','op':'gte','value':21}]}""";
    static final String YOUNG_SAVERS = """
            {'all':[
              {'field':'ageYears','op':'between','value':[21,30]},
              {'field':'accountTypes','op':'excludes','value':'Savings'}]}""";

    /** Spec §13.3: 38, client since Feb 2017, Savings only, SGD 62,000, QUIET, converted in Savings Booster Q1. */
    private static final ClientAttributes TAN_WEI_LING = new ClientAttributes(38, 116, EngagementState.QUIET,
            Set.of("Savings"), 1, DepositBand.SGD_50K_PLUS, 8, Set.of(Product.SAVINGS_ACCOUNT));
    /** 52, Savings and Checking, SGD 10K-50K, DORMANT for over a year. */
    private static final ClientAttributes RAJESH_KUMAR = new ClientAttributes(52, 200, EngagementState.DORMANT,
            Set.of("Savings", "Checking"), 2, DepositBand.SGD_10K_50K, 14, Set.of());
    /** 24, Checking only, three months a client. */
    private static final ClientAttributes YOUNG_CLIENT = new ClientAttributes(24, 3, EngagementState.ACTIVE,
            Set.of("Checking"), 1, DepositBand.BELOW_10K, 1, Set.of());

    private static boolean matches(String criteria, ClientAttributes client) {
        return CriteriaEvaluator.matches(CriteriaParser.parse(json(criteria)), client);
    }

    private static List<String> fit(String productFit, ClientAttributes client) {
        return CriteriaEvaluator.matchingProductFit(CriteriaParser.parseProductFit(json(productFit)), client)
                .stream().map(ProductFitRule::label).toList();
    }

    @Test
    void tanWeiLingIsTheFixedDepositTarget() {
        assertThat(matches(FD_PROMO, TAN_WEI_LING)).isTrue();
        // The worked example in spec §8.3 gives her +10 for each of these.
        assertThat(fit(FD_PROMO_FIT, TAN_WEI_LING)).containsExactly("Opened with SGD 50,000+", "Client for 3+ years");
        assertThat(matches(REACTIVATION, TAN_WEI_LING)).isTrue();
        assertThat(matches(BUSINESS_CROSS_SELL, TAN_WEI_LING)).isFalse();
        assertThat(matches(YOUNG_SAVERS, TAN_WEI_LING)).isFalse();
    }

    @Test
    void rajeshKumarIsForReactivationNotTheFixedDeposit() {
        assertThat(matches(REACTIVATION, RAJESH_KUMAR)).isTrue();
        assertThat(CriteriaEvaluator.firstFailingCondition(CriteriaParser.parse(json(FD_PROMO)), RAJESH_KUMAR))
                .get().extracting(Condition::field).isEqualTo(CriteriaField.ENGAGEMENT_STATE);
        assertThat(matches(BUSINESS_CROSS_SELL, RAJESH_KUMAR)).isTrue();
        assertThat(fit(BUSINESS_CROSS_SELL_FIT, RAJESH_KUMAR)).containsExactly("Holds 2+ accounts");
    }

    @Test
    void aYoungClientWithoutSavingsIsAYoungSaver() {
        assertThat(matches(YOUNG_SAVERS, YOUNG_CLIENT)).isTrue();
        assertThat(matches(SAVINGS_BOOSTER, YOUNG_CLIENT)).isTrue();
        assertThat(matches(FD_PROMO, YOUNG_CLIENT)).isFalse();
        assertThat(matches(REACTIVATION, YOUNG_CLIENT)).isFalse();
    }
}
