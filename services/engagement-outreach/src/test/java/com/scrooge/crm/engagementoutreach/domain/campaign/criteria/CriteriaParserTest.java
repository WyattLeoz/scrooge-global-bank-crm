package com.scrooge.crm.engagementoutreach.domain.campaign.criteria;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Everything not explicitly allowed is rejected, with a JSON pointer to the offending part. */
class CriteriaParserTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    static JsonNode json(String text) {
        return JSON.readTree(text.replace('\'', '"'));
    }

    /** Wraps conditions in {"all": [...]}. */
    private static JsonNode all(String conditions) {
        return json("{'all': [" + conditions + "]}");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "protected attribute     | {'field':'gender','op':'in','value':['F']}                  | /all/0/field   | Unknown field 'gender'",
            "unknown operator        | {'field':'ageYears','op':'drop','value':1}                  | /all/0/op      | Unknown operator 'drop'",
            "operator not for field  | {'field':'ageYears','op':'includes','value':1}              | /all/0/op      | not allowed for ageYears",
            "eq on a number          | {'field':'tenureMonths','op':'eq','value':1}                | /all/0/op      | not allowed",
            "between with one value  | {'field':'ageYears','op':'between','value':[25]}            | /all/0/value   | exactly two numbers",
            "between not a list      | {'field':'ageYears','op':'between','value':25}              | /all/0/value   | exactly two numbers",
            "between bad second      | {'field':'ageYears','op':'between','value':[25,'x']}        | /all/0/value/1 | whole number",
            "between min above max   | {'field':'ageYears','op':'between','value':[65,25]}         | /all/0/value   | min <= max",
            "unknown deposit band    | {'field':'depositBand','op':'gte','value':'SGD_1M'}         | /all/0/value   | Expected one of",
            "band not text           | {'field':'depositBand','op':'gte','value':2}                | /all/0/value   | Expected one of",
            "empty in-list           | {'field':'engagementState','op':'in','value':[]}            | /all/0/value   | non-empty list",
            "in-list not a list      | {'field':'engagementState','op':'in','value':'ACTIVE'}      | /all/0/value   | non-empty list",
            "unknown state           | {'field':'engagementState','op':'in','value':['ACTIVE','SLEEPY']} | /all/0/value/1 | Expected one of",
            "duplicate state         | {'field':'engagementState','op':'in','value':['ACTIVE','ACTIVE']} | /all/0/value/1 | Duplicate",
            "unknown account type    | {'field':'accountTypes','op':'includes','value':'Gold'}     | /all/0/value   | Expected one of",
            "number as text          | {'field':'ageYears','op':'gte','value':'25'}                | /all/0/value   | whole number",
            "negative number         | {'field':'ageYears','op':'gte','value':-1}                  | /all/0/value   | whole number",
            "number too large        | {'field':'ageYears','op':'lte','value':1201}                | /all/0/value   | whole number",
            "fraction                | {'field':'ageYears','op':'gte','value':2.5}                 | /all/0/value   | whole number",
            "huge number             | {'field':'ageYears','op':'gte','value':99999999999}         | /all/0/value   | whole number",
            "missing value           | {'field':'ageYears','op':'gte'}                             | /all/0/value   | 'value' is required",
            "missing field           | {'op':'gte','value':1}                                      | /all/0/field   | 'field' is required",
            "field not text          | {'field':3,'op':'gte','value':1}                            | /all/0/field   | 'field' is required",
            "missing operator        | {'field':'ageYears','value':1}                              | /all/0/op      | 'op' is required",
            "smuggled key            | {'field':'ageYears','op':'gte','value':1,'sql':'1=1'}       | /all/0/sql     | Unexpected key 'sql'",
            "condition not an object | 'ageYears >= 25'                                            | /all/0         | Expected an object",
    })
    void rejectsWithAPointer(String name, String condition, String pointer, String message) {
        assertThatThrownBy(() -> CriteriaParser.parse(all(condition)))
                .isInstanceOfSatisfying(CriteriaException.class, error -> {
                    assertThat(error.pointer()).isEqualTo(pointer);
                    assertThat(error.getMessage()).contains(message);
                });
    }

    @Test
    void pointerNamesTheConditionsPosition() {
        JsonNode criteria = all("{'field':'ageYears','op':'gte','value':25},"
                + "{'field':'accountTypes','op':'includes','value':'Savings'},"
                + "{'field':'depositBand','op':'drop','value':'SGD_10K_50K'}");

        assertThatThrownBy(() -> CriteriaParser.parse(criteria))
                .isInstanceOfSatisfying(CriteriaException.class, error -> assertThat(error.pointer()).isEqualTo("/all/2/op"));
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "'any' groups         | {'any':[]}                | /any",
            "empty list           | {'all':[]}                | /all",
            "missing list         | {}                        | /all",
            "list is not a list   | {'all':{}}                | /all",
            "not an object        | []                        | \"\"",
    })
    void rejectsTheWrongShape(String name, String criteria, String pointer) {
        assertThatThrownBy(() -> CriteriaParser.parse(json(criteria)))
                .isInstanceOfSatisfying(CriteriaException.class, error -> assertThat(error.pointer()).isEqualTo(pointer));
    }

    @Test
    void numbersBecomeInclusiveRanges() {
        CriteriaSpec spec = CriteriaParser.parse(all("{'field':'ageYears','op':'gte','value':25},"
                + "{'field':'activeAccountCount','op':'lte','value':3},"
                + "{'field':'tenureMonths','op':'between','value':[12,36]}"));

        assertThat(spec.conditions()).containsExactly(
                new Condition.Range(CriteriaField.AGE_YEARS, Operator.GTE, 25, Integer.MAX_VALUE),
                new Condition.Range(CriteriaField.ACTIVE_ACCOUNT_COUNT, Operator.LTE, 0, 3),
                new Condition.Range(CriteriaField.TENURE_MONTHS, Operator.BETWEEN, 12, 36));
    }

    @Test
    void depositBandsBecomeRangesOfPositions() {
        CriteriaSpec spec = CriteriaParser.parse(all("{'field':'depositBand','op':'gte','value':'SGD_10K_50K'},"
                + "{'field':'depositBand','op':'lte','value':'SGD_10K_50K'},"
                + "{'field':'depositBand','op':'eq','value':'SGD_50K_PLUS'}"));

        assertThat(spec.conditions()).containsExactly(
                new Condition.Range(CriteriaField.DEPOSIT_BAND, Operator.GTE, 1, 2),
                new Condition.Range(CriteriaField.DEPOSIT_BAND, Operator.LTE, 0, 1),
                new Condition.Range(CriteriaField.DEPOSIT_BAND, Operator.EQ, 2, 2));
    }

    @Test
    void namedValuesAreKeptAsNames() {
        CriteriaSpec spec = CriteriaParser.parse(all("{'field':'engagementState','op':'notIn','value':['DORMANT','QUIET']},"
                + "{'field':'convertedProducts','op':'excludes','value':'FIXED_DEPOSIT'}"));

        assertThat(spec.conditions()).containsExactly(
                new Condition.OneOf(CriteriaField.ENGAGEMENT_STATE, Operator.NOT_IN, Set.of("DORMANT", "QUIET")),
                new Condition.Contains(CriteriaField.CONVERTED_PRODUCTS, Operator.EXCLUDES, "FIXED_DEPOSIT"));
    }

    @Test
    void parsesProductFit() {
        var rules = CriteriaParser.parseProductFit(json("[{'label':' Opened with SGD 50,000+ ',"
                + "'condition':{'field':'depositBand','op':'gte','value':'SGD_50K_PLUS'}}]"));

        assertThat(rules).containsExactly(new ProductFitRule("Opened with SGD 50,000+",
                new Condition.Range(CriteriaField.DEPOSIT_BAND, Operator.GTE, 2, 2)));
        assertThat(CriteriaParser.parseProductFit(json("[]"))).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', value = {
            "not a list          | {}                                                                    | \"\"",
            "rule not an object  | ['x']                                                                 | /0",
            "missing label       | [{'condition':{'field':'ageYears','op':'gte','value':1}}]             | /0/label",
            "blank label         | [{'label':' ','condition':{'field':'ageYears','op':'gte','value':1}}] | /0/label",
            "label not text      | [{'label':5,'condition':{'field':'ageYears','op':'gte','value':1}}]   | /0/label",
            "smuggled key        | [{'label':'x','weight':99,'condition':{}}]                            | /0/weight",
            "bad condition       | [{'label':'x','condition':{'field':'ageYears','op':'gte','value':1}},{'label':'y','condition':{'field':'gender','op':'in','value':['F']}}] | /1/condition/field",
            "missing condition   | [{'label':'x'}]                                                       | /0/condition",
    })
    void rejectsBadProductFit(String name, String productFit, String pointer) {
        assertThatThrownBy(() -> CriteriaParser.parseProductFit(json(productFit)))
                .isInstanceOfSatisfying(CriteriaException.class, error -> assertThat(error.pointer()).isEqualTo(pointer));
    }

    @Test
    void rejectsAnOverlongProductFitLabel() {
        String label = "x".repeat(CriteriaParser.MAX_LABEL_LENGTH + 1);

        assertThatThrownBy(() -> CriteriaParser.parseProductFit(json("[{'label':'" + label
                + "','condition':{'field':'ageYears','op':'gte','value':1}}]")))
                .isInstanceOfSatisfying(CriteriaException.class, error -> assertThat(error.pointer()).isEqualTo("/0/label"));
        assertThatThrownBy(() -> CriteriaParser.parseProductFit(null)).isInstanceOf(CriteriaException.class);
    }
}
