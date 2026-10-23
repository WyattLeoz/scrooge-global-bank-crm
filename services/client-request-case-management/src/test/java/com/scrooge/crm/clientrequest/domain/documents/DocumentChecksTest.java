package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Check;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Facts;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Outcome;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DocumentChecksTest {

    static final LocalDate TODAY = LocalDate.of(2026, 10, 23);
    static final Facts FACTS = new Facts("Tan Wei Ming", Set.of(new BigDecimal("45.90")), TODAY);
    static final String NEW_ADDRESS = "Blk 412 Bedok North Ave 2 #05-118 Singapore 460412";

    static Extraction bill(String name, String address, LocalDate issued) {
        return new Extraction(DocumentKind.UTILITY_BILL, List.of(name), address, issued, null, "Lion City Utilities", null, null, List.of(),
            NEW_ADDRESS, null, Map.of("address", "page 1, top left", "issueDate", "page 1, top right"));
    }

    static Map<String, Outcome> outcomes(List<Check> checks) {
        return checks.stream().collect(java.util.stream.Collectors.toMap(Check::rule, Check::outcome, (a, b) -> a, java.util.LinkedHashMap::new));
    }

    @Test
    void aRecentBillInTheClientsNameAtTheNewAddressPassesEveryCheckWithItsEvidence() {
        List<Check> checks = DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, bill("MR TAN WEI MING", NEW_ADDRESS, TODAY.minusDays(21)), FACTS);
        assertThat(outcomes(checks)).containsExactly(
            Map.entry("kind", Outcome.PASS), Map.entry("name", Outcome.PASS), Map.entry("recent", Outcome.PASS), Map.entry("address", Outcome.PASS));
        assertThat(checks.get(0).evidence()).isEqualTo("It is a utility bill from Lion City Utilities");
        assertThat(checks.get(2).evidence()).isEqualTo("Dated 2 Oct 2026 (page 1, top right)");
    }

    @Test
    void eachWayABillCanFallShortFailsItsOwnCheckAndSaysWhy() {
        Map<String, Outcome> otherPerson = outcomes(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS,
            bill("Lim Mei Ling", NEW_ADDRESS, TODAY.minusDays(5)), FACTS));
        assertThat(otherPerson).containsEntry("name", Outcome.FAIL).containsEntry("address", Outcome.PASS);

        List<Check> old = DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, bill("Tan Wei Ming", NEW_ADDRESS, TODAY.minusMonths(5)), FACTS);
        assertThat(old.get(2).outcome()).isEqualTo(Outcome.FAIL);
        assertThat(old.get(2).evidence()).contains("23 May 2026").contains("more than 3 months ago");

        assertThat(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, bill("Tan Wei Ming", NEW_ADDRESS, TODAY.plusDays(3)), FACTS).get(2).evidence())
            .contains("in the future");

        List<Check> elsewhere = DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS,
            bill("Tan Wei Ming", "Blk 23 Jalan Bukit Merah #08-41 Singapore 150023", TODAY.minusDays(5)), FACTS);
        assertThat(elsewhere.get(3).outcome()).isEqualTo(Outcome.FAIL);
        assertThat(elsewhere.get(3).evidence()).contains("Blk 23 Jalan Bukit Merah").contains("Asked for: " + NEW_ADDRESS);
    }

    @Test
    void whatCannotBeReadOrComparedIsUnknownNotAPass() {
        Extraction unreadable = new Extraction(DocumentKind.UNREADABLE, List.of(), null, null, null, null, null, null, List.of(), null, null, null);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, unreadable, FACTS)).values()).containsOnly(Outcome.UNKNOWN);
        Facts noRecords = new Facts(null, Set.of(), TODAY);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, bill("Tan Wei Ming", NEW_ADDRESS, TODAY), noRecords)))
            .containsEntry("name", Outcome.UNKNOWN);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, bill("Jason Tan Wei Ming", NEW_ADDRESS, TODAY), FACTS)))
            .containsEntry("name", Outcome.UNKNOWN);
    }

    @Test
    void anIdentityDocumentIsInTheClientsNameAndNotExpired() {
        Extraction passport = new Extraction(DocumentKind.PASSPORT, List.of("TAN WEI MING"), null, null, LocalDate.of(2031, 3, 1), null, null, null,
            List.of(), null, null, null);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.IDENTITY_DOCUMENT, passport, FACTS)).values()).containsOnly(Outcome.PASS);
        Extraction expired = new Extraction(DocumentKind.PASSPORT, List.of("TAN WEI MING"), null, null, LocalDate.of(2025, 3, 1), null, null, null,
            List.of(), null, null, null);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.IDENTITY_DOCUMENT, expired, FACTS))).containsEntry("expiry", Outcome.FAIL);
        Extraction card = new Extraction(DocumentKind.ID_CARD, List.of("TAN WEI MING"), null, null, null, null, null, null, List.of(), null, null, null);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.IDENTITY_DOCUMENT, card, FACTS))).containsEntry("expiry", Outcome.PASS);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.IDENTITY_DOCUMENT, bill("Tan Wei Ming", NEW_ADDRESS, TODAY), FACTS)))
            .containsEntry("kind", Outcome.FAIL);
    }

    @Test
    void aStatementPassesOnlyWhenItListsTheDisputedAmount() {
        Extraction statement = new Extraction(DocumentKind.CARD_STATEMENT, List.of("Tan Wei Ming"), null, null, null, "Merlion Bank",
            LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), List.of(
                new Extraction.Line(LocalDate.of(2026, 10, 12), "GRABFOOD", new BigDecimal("-45.90")),
                new Extraction.Line(LocalDate.of(2026, 10, 13), "NTUC", new BigDecimal("-12.40"))), null, null, null);
        List<Check> checks = DocumentChecks.check(RequirementCode.STATEMENT, statement, FACTS);
        assertThat(outcomes(checks).values()).containsOnly(Outcome.PASS);
        assertThat(checks.get(2).evidence()).isEqualTo("12 Oct 2026 · GRABFOOD · S$45.90");

        Facts otherAmount = new Facts("Tan Wei Ming", Set.of(new BigDecimal("320.00")), TODAY);
        Check missing = DocumentChecks.check(RequirementCode.STATEMENT, statement, otherAmount).get(2);
        assertThat(missing.outcome()).isEqualTo(Outcome.FAIL);
        assertThat(missing.evidence()).isEqualTo("No transaction of S$320.00 among the 2 listed. The statement covers 1 Oct 2026 to 31 Oct 2026.");
        assertThat(DocumentChecks.check(RequirementCode.STATEMENT, statement, new Facts("Tan Wei Ming", Set.of(), TODAY)).get(2).outcome())
            .isEqualTo(Outcome.UNKNOWN);
    }

    @Test
    void aMarriageCertificateNamesTheClientAndTheSpouseWhoseSurnameTheyTake() {
        Facts bride = new Facts("Lim Mei Ling", Set.of(), TODAY);
        Extraction certificate = new Extraction(DocumentKind.MARRIAGE_CERTIFICATE, List.of("TAN WEI MING", "LIM MEI LING"), null,
            LocalDate.of(2026, 9, 1), null, null, null, null, List.of(), null, "Tan Mei Ling", null);
        List<Check> checks = DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, certificate, bride);
        assertThat(outcomes(checks)).containsExactly(Map.entry("kind", Outcome.PASS), Map.entry("party", Outcome.PASS),
            Map.entry("spouse-surname", Outcome.PASS));
        assertThat(checks.get(2).evidence()).isEqualTo("Tan Mei Ling takes tan from \"TAN WEI MING\"");
        Extraction otherCouple = new Extraction(DocumentKind.MARRIAGE_CERTIFICATE, List.of("NG KAI LUN", "WONG SU YIN"), null, null, null, null,
            null, null, List.of(), null, "Tan Mei Ling", null);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, otherCouple, bride)))
            .containsEntry("party", Outcome.FAIL).containsEntry("spouse-surname", Outcome.FAIL);
    }

    @Test
    void aDeedPollShowsTheNewName() {
        Extraction deedPoll = new Extraction(DocumentKind.DEED_POLL, List.of("TAN MEI LING"), null, LocalDate.of(2026, 9, 1), null, null, null,
            null, List.of(), null, "Tan Mei Ling", null);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, deedPoll, FACTS)))
            .containsOnlyKeys("kind", "new-name").containsEntry("new-name", Outcome.PASS);
        Extraction wrongName = new Extraction(DocumentKind.DEED_POLL, List.of("Lim Mei Xin"), null, null, null, null, null, null, List.of(), null,
            "Tan Mei Ling", null);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, wrongName, FACTS))).containsEntry("new-name", Outcome.FAIL);
    }

    @Test
    void aNameChangeDocumentIsCheckedAsOneEvenWhenTheEmailDoesNotSayTheNewName() {
        Extraction deedPoll = new Extraction(DocumentKind.DEED_POLL, List.of("TAN MEI LING"), NEW_ADDRESS, LocalDate.of(2026, 9, 1), null, null,
            null, null, List.of(), null, null, null);
        assertThat(outcomes(DocumentChecks.check(RequirementCode.PROOF_OF_NEW_DETAILS, deedPoll, FACTS)))
            .containsExactly(Map.entry("kind", Outcome.PASS), Map.entry("new-name", Outcome.UNKNOWN));
    }

    @Test
    void theNewAddressIsTakenFromTheEmailsOnePostalCode() {
        assertThat(RequestedChange.address("I moved to Blk 412 Bedok North Ave 2 # 05 - 118, Singapore 460412.")).contains("#05-118, Singapore 460412");
        assertThat(RequestedChange.address("New address: 12 Jalan Kembangan, 419123")).contains("Singapore 419123");
        assertThat(RequestedChange.address("From 150023 to 460412")).isEmpty();
        assertThat(RequestedChange.address("No address here")).isEmpty();
    }

    @Test
    void aDocumentIsMatchedToTheChecklistItemItIsEvidenceFor() {
        assertThat(DocumentChecks.requirementFor(DocumentKind.PASSPORT, RequestCategory.PERSONAL_DETAILS_CHANGE)).contains(RequirementCode.IDENTITY_DOCUMENT);
        assertThat(DocumentChecks.requirementFor(DocumentKind.UTILITY_BILL, RequestCategory.PERSONAL_DETAILS_CHANGE)).contains(RequirementCode.PROOF_OF_NEW_DETAILS);
        assertThat(DocumentChecks.requirementFor(DocumentKind.BANK_STATEMENT, RequestCategory.TRANSACTION_DISPUTE)).contains(RequirementCode.STATEMENT);
        assertThat(DocumentChecks.requirementFor(DocumentKind.OTHER, RequestCategory.TRANSACTION_DISPUTE)).isEmpty();
        assertThat(DocumentChecks.check(RequirementCode.DISPUTE_REASON, bill("Tan Wei Ming", NEW_ADDRESS, TODAY), FACTS)).isEmpty();
    }
}
