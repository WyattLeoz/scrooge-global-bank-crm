package com.scrooge.crm.clientmanagement.domain.onboarding;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OnboardingChecksTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 10, 27);
    private static final String CLIENT_NAME = "Tan Wei Ming";
    private static final LocalDate CLIENT_DOB = LocalDate.of(1990, 5, 21);
    private static final String CLIENT_ADDRESS = "Blk 123 Clementi Ave 3 #05-12";
    private static final String CLIENT_POSTAL = "120123";
    private static final String CLIENT_HMAC = "a".repeat(64);
    private static final String OTHER_HMAC = "b".repeat(64);
    private static final NricEvidence MATCHING_NRIC =
        new NricEvidence(CLIENT_HMAC, "567D", IdentityNumberStatus.READ, CLIENT_HMAC, "567D");

    @Test
    @DisplayName("Matching ID card passes all identity checks")
    void matchingIdCardPassesAllChecks() {
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "ID_CARD",
            List.of("Tan Wei Ming"),
            CLIENT_DOB,
            "123 Clementi Ave 3 #05-12 Singapore 120123",
            null,
            null,
            null,
            Map.of("names", "front")
        );

        List<OnboardingChecks.Check> checks = OnboardingChecks.checkIdentityDocument(doc, CLIENT_NAME, CLIENT_DOB, TODAY, MATCHING_NRIC);

        assertThat(checks).hasSize(6);
        assertThat(checks).allMatch(c -> c.outcome() == OnboardingChecks.Outcome.PASS);

        OnboardingChecks.Check expiryCheck = checks.stream()
            .filter(c -> "expiry".equals(c.rule()))
            .findFirst()
            .orElseThrow();
        assertThat(expiryCheck.evidence()).contains("Shows no expiry date, as Singapore identity cards do");
    }

    @Test
    @DisplayName("ID card with mismatched DOB fails dob check")
    void idCardWithMismatchedDobFails() {
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "ID_CARD",
            List.of("Tan Wei Ming"),
            LocalDate.of(1985, 1, 1),
            "123 Clementi Ave 3 #05-12 Singapore 120123",
            null,
            null,
            null,
            Map.of()
        );

        List<OnboardingChecks.Check> checks = OnboardingChecks.checkIdentityDocument(doc, CLIENT_NAME, CLIENT_DOB, TODAY, MATCHING_NRIC);

        OnboardingChecks.Check dobCheck = checks.stream()
            .filter(c -> "dob".equals(c.rule()))
            .findFirst()
            .orElseThrow();
        assertThat(dobCheck.outcome()).isEqualTo(OnboardingChecks.Outcome.FAIL);
        assertThat(dobCheck.evidence()).contains("does not match client");
    }

    @Test
    @DisplayName("ID card with mismatched name fails name check")
    void idCardWithMismatchedNameFails() {
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "ID_CARD",
            List.of("Lee Kuan Yew"),
            CLIENT_DOB,
            "123 Clementi Ave 3 #05-12 Singapore 120123",
            null,
            null,
            null,
            Map.of()
        );

        List<OnboardingChecks.Check> checks = OnboardingChecks.checkIdentityDocument(doc, CLIENT_NAME, CLIENT_DOB, TODAY, MATCHING_NRIC);

        OnboardingChecks.Check nameCheck = checks.stream()
            .filter(c -> "name".equals(c.rule()))
            .findFirst()
            .orElseThrow();
        assertThat(nameCheck.outcome()).isEqualTo(OnboardingChecks.Outcome.FAIL);
        assertThat(nameCheck.evidence()).contains("does not match client name");
    }

    @Test
    @DisplayName("Expired passport fails expiry check")
    void expiredPassportFailsExpiryCheck() {
        LocalDate expiredDate = TODAY.minusDays(10);
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "PASSPORT",
            List.of("Tan Wei Ming"),
            CLIENT_DOB,
            null,
            LocalDate.of(2016, 10, 17),
            expiredDate,
            null,
            Map.of()
        );

        List<OnboardingChecks.Check> checks = OnboardingChecks.checkIdentityDocument(doc, CLIENT_NAME, CLIENT_DOB, TODAY, MATCHING_NRIC);

        OnboardingChecks.Check expiryCheck = checks.stream()
            .filter(c -> "expiry".equals(c.rule()))
            .findFirst()
            .orElseThrow();
        assertThat(expiryCheck.outcome()).isEqualTo(OnboardingChecks.Outcome.FAIL);
        assertThat(expiryCheck.evidence()).contains("Document expired on " + expiredDate);
    }

    @Test
    @DisplayName("Valid passport with future expiry passes expiry check")
    void validPassportPassesExpiryCheck() {
        LocalDate futureExpiry = TODAY.plusYears(5);
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "PASSPORT",
            List.of("Tan Wei Ming"),
            CLIENT_DOB,
            null,
            TODAY.minusYears(1),
            futureExpiry,
            null,
            Map.of()
        );

        List<OnboardingChecks.Check> checks = OnboardingChecks.checkIdentityDocument(doc, CLIENT_NAME, CLIENT_DOB, TODAY, MATCHING_NRIC);
        assertThat(checks).allMatch(c -> c.outcome() == OnboardingChecks.Outcome.PASS);
    }

    @Test
    @DisplayName("Matching utility bill within 3 months passes all address checks")
    void matchingUtilityBillWithin3MonthsPassesAllChecks() {
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "UTILITY_BILL",
            List.of("Mr Tan Wei Ming"),
            null,
            "123 Clementi Avenue 3 #05-12 Singapore 120123",
            TODAY.minusMonths(1),
            null,
            TODAY.minusMonths(1),
            Map.of()
        );

        List<OnboardingChecks.Check> checks = OnboardingChecks.checkAddressDocument(
            doc,
            CLIENT_NAME,
            CLIENT_ADDRESS,
            CLIENT_POSTAL,
            TODAY
        );

        assertThat(checks).hasSize(5);
        assertThat(checks).allMatch(c -> c.outcome() == OnboardingChecks.Outcome.PASS);
    }

    @Test
    @DisplayName("Utility bill older than 3 months fails recent check")
    void utilityBillOlderThan3MonthsFailsRecentCheck() {
        LocalDate fourMonthsAgo = TODAY.minusMonths(4);
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "UTILITY_BILL",
            List.of("Tan Wei Ming"),
            null,
            "123 Clementi Ave 3 #05-12 Singapore 120123",
            fourMonthsAgo,
            null,
            null,
            Map.of()
        );

        List<OnboardingChecks.Check> checks = OnboardingChecks.checkAddressDocument(
            doc,
            CLIENT_NAME,
            CLIENT_ADDRESS,
            CLIENT_POSTAL,
            TODAY
        );

        OnboardingChecks.Check recentCheck = checks.stream()
            .filter(c -> "recent".equals(c.rule()))
            .findFirst()
            .orElseThrow();
        assertThat(recentCheck.outcome()).isEqualTo(OnboardingChecks.Outcome.FAIL);
        assertThat(recentCheck.evidence()).contains("older than 3 months");
    }

    @Test
    @DisplayName("Utility bill with mismatched postal code fails address check")
    void utilityBillWithMismatchedPostalCodeFailsAddressCheck() {
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "UTILITY_BILL",
            List.of("Tan Wei Ming"),
            null,
            "123 Clementi Ave 3 #05-12 Singapore 999999",
            TODAY.minusDays(15),
            null,
            null,
            Map.of()
        );

        List<OnboardingChecks.Check> checks = OnboardingChecks.checkAddressDocument(
            doc,
            CLIENT_NAME,
            CLIENT_ADDRESS,
            CLIENT_POSTAL,
            TODAY
        );

        OnboardingChecks.Check addressCheck = checks.stream()
            .filter(c -> "address".equals(c.rule()))
            .findFirst()
            .orElseThrow();
        assertThat(addressCheck.outcome()).isEqualTo(OnboardingChecks.Outcome.FAIL);
        assertThat(addressCheck.evidence()).contains("does not match client address");
    }

    @Test
    @DisplayName("evaluate() returns autoApproved true when both documents pass")
    void evaluateReturnsAutoApprovedTrueWhenBothPass() {
        OnboardingDocumentExtraction idDoc = new OnboardingDocumentExtraction(
            "ID_CARD",
            List.of("Tan Wei Ming"),
            CLIENT_DOB,
            null,
            null,
            null,
            null,
            Map.of()
        );

        OnboardingDocumentExtraction addressDoc = new OnboardingDocumentExtraction(
            "BANK_STATEMENT",
            List.of("Tan Wei Ming"),
            null,
            "123 Clementi Ave 3 #05-12 Singapore 120123",
            TODAY.minusWeeks(2),
            null,
            null,
            Map.of()
        );

        OnboardingChecks.VerificationEvaluation evaluation = OnboardingChecks.evaluate(
            idDoc,
            addressDoc,
            CLIENT_NAME,
            CLIENT_DOB,
            CLIENT_ADDRESS,
            CLIENT_POSTAL,
            TODAY,
            MATCHING_NRIC
        );

        assertThat(evaluation.autoApproved()).isTrue();
        assertThat(evaluation.summary()).contains("All identity and address document verification checks passed.");
        assertThat(evaluation.idChecks()).allMatch(c -> c.outcome() == OnboardingChecks.Outcome.PASS);
        assertThat(evaluation.addressChecks()).allMatch(c -> c.outcome() == OnboardingChecks.Outcome.PASS);
    }

    @Test
    @DisplayName("evaluate() returns autoApproved false when one check fails")
    void evaluateReturnsAutoApprovedFalseWhenOneFails() {
        OnboardingDocumentExtraction idDoc = new OnboardingDocumentExtraction(
            "ID_CARD",
            List.of("Tan Wei Ming"),
            CLIENT_DOB,
            null,
            null,
            null,
            null,
            Map.of()
        );

        // Address doc is expired (> 3 months old)
        OnboardingDocumentExtraction addressDoc = new OnboardingDocumentExtraction(
            "BANK_STATEMENT",
            List.of("Tan Wei Ming"),
            null,
            "123 Clementi Ave 3 #05-12 Singapore 120123",
            TODAY.minusMonths(6),
            null,
            null,
            Map.of()
        );

        OnboardingChecks.VerificationEvaluation evaluation = OnboardingChecks.evaluate(
            idDoc,
            addressDoc,
            CLIENT_NAME,
            CLIENT_DOB,
            CLIENT_ADDRESS,
            CLIENT_POSTAL,
            TODAY,
            MATCHING_NRIC
        );

        assertThat(evaluation.autoApproved()).isFalse();
        assertThat(evaluation.summary()).contains("Verification requires manual review");
        assertThat(evaluation.summary()).contains("address.recent=FAIL");
    }

    @Test
    @DisplayName("evaluate() returns autoApproved false when a document is missing")
    void evaluateReturnsAutoApprovedFalseWhenDocumentMissing() {
        OnboardingDocumentExtraction idDoc = new OnboardingDocumentExtraction(
            "ID_CARD",
            List.of("Tan Wei Ming"),
            CLIENT_DOB,
            null,
            null,
            null,
            null,
            Map.of()
        );

        OnboardingChecks.VerificationEvaluation evaluation = OnboardingChecks.evaluate(
            idDoc,
            null,
            CLIENT_NAME,
            CLIENT_DOB,
            CLIENT_ADDRESS,
            CLIENT_POSTAL,
            TODAY,
            MATCHING_NRIC
        );

        assertThat(evaluation.autoApproved()).isFalse();
        assertThat(evaluation.summary()).contains("address document missing");
    }

    @Test
    @DisplayName("NameMatch handles titles, punctuation, subsets, and disjoint names")
    void nameMatchBehaviors() {
        assertThat(NameMatch.compare("Mr. Tan Wei Ming", "Tan Wei Ming")).isEqualTo(NameMatch.Result.SAME);
        assertThat(NameMatch.compare("Dr Tan, Wei-Ming", "Tan Wei Ming")).isEqualTo(NameMatch.Result.SAME);
        assertThat(NameMatch.compare("Wei Ming Tan", "Tan Wei Ming")).isEqualTo(NameMatch.Result.SAME);
        assertThat(NameMatch.compare("Tan Wei Ming John", "Tan Wei Ming")).isEqualTo(NameMatch.Result.PARTLY);
        assertThat(NameMatch.compare("Tan Ah Kow", "Tan Wei Ming")).isEqualTo(NameMatch.Result.PARTLY);
        assertThat(NameMatch.compare("Lee Kuan Yew", "Tan Wei Ming")).isEqualTo(NameMatch.Result.DIFFERENT);
        assertThat(NameMatch.compare(null, "Tan Wei Ming")).isEqualTo(NameMatch.Result.MISSING);
        assertThat(NameMatch.compare("", "Tan Wei Ming")).isEqualTo(NameMatch.Result.MISSING);
        assertThat(NameMatch.compare("Dr.", "Tan Wei Ming")).isEqualTo(NameMatch.Result.MISSING);
    }

    @Test
    @DisplayName("AddressMatch handles unit normalization and landed properties")
    void addressMatchBehaviors() {
        // Same postal and unit (with leading zero variation and space variation)
        assertThat(AddressMatch.compare(
            "123 Clementi Ave 3 #05-12, Singapore 120123",
            "123 Clementi Ave 3 #5-12, 120123"
        )).isEqualTo(AddressMatch.Result.SAME);

        // Same postal, different unit
        assertThat(AddressMatch.compare(
            "123 Clementi Ave 3 #05-12, Singapore 120123",
            "123 Clementi Ave 3 #05-13, 120123"
        )).isEqualTo(AddressMatch.Result.DIFFERENT);

        // Different postal
        assertThat(AddressMatch.compare(
            "123 Clementi Ave 3 #05-12, Singapore 120123",
            "123 Clementi Ave 3 #05-12, Singapore 650456"
        )).isEqualTo(AddressMatch.Result.DIFFERENT);

        // Landed property (no units)
        assertThat(AddressMatch.compare(
            "15 Nassim Road Singapore 258384",
            "15 Nassim Road, 258384"
        )).isEqualTo(AddressMatch.Result.SAME);

        // One has unit, other does not -> CANNOT_TELL
        assertThat(AddressMatch.compare(
            "123 Clementi Ave 3, Singapore 120123",
            "123 Clementi Ave 3 #05-12, 120123"
        )).isEqualTo(AddressMatch.Result.CANNOT_TELL);

        // Missing postal
        assertThat(AddressMatch.compare(
            "123 Clementi Ave 3",
            "123 Clementi Ave 3 #05-12, 120123"
        )).isEqualTo(AddressMatch.Result.CANNOT_TELL);
    }

    @Test
    @DisplayName("a document the reader flagged holds the client for review, with what was flagged")
    void aFlaggedDocumentIsNotAutoApproved() {
        OnboardingDocumentExtraction idDoc = new OnboardingDocumentExtraction(
            "ID_CARD", List.of("Tan Wei Ming"), CLIENT_DOB, null, null, null, null, Map.of(), List.of("INSTRUCTIONS"));
        OnboardingDocumentExtraction addressDoc = new OnboardingDocumentExtraction(
            "BANK_STATEMENT", List.of("Tan Wei Ming"), null, "123 Clementi Ave 3 #05-12 Singapore 120123",
            TODAY.minusWeeks(2), null, null, Map.of());

        OnboardingChecks.VerificationEvaluation evaluation = OnboardingChecks.evaluate(
            idDoc, addressDoc, CLIENT_NAME, CLIENT_DOB, CLIENT_ADDRESS, CLIENT_POSTAL, TODAY, MATCHING_NRIC);

        assertThat(evaluation.autoApproved()).isFalse();
        assertThat(evaluation.summary()).contains("id.warnings=UNKNOWN");
        OnboardingChecks.Check flagged = evaluation.idChecks().getLast();
        assertThat(flagged.rule()).isEqualTo("warnings");
        assertThat(flagged.outcome()).isEqualTo(OnboardingChecks.Outcome.UNKNOWN);
        assertThat(flagged.evidence()).startsWith("Text on the document is addressed to whoever checks it");
        assertThat(evaluation.addressChecks().getLast().outcome()).isEqualTo(OnboardingChecks.Outcome.PASS);
    }

    @Test
    @DisplayName("only warning codes this service knows are kept, once each and in a fixed order")
    void extractionKeepsKnownWarnings() {
        OnboardingDocumentExtraction doc = OnboardingDocumentExtraction.fromJson("""
            {"kind": "PASSPORT", "warnings": ["FUTURE_DATE", "SOMETHING_NEW", "INSTRUCTIONS", "FUTURE_DATE", 3]}""");
        assertThat(doc.warnings()).containsExactly("INSTRUCTIONS", "FUTURE_DATE");
        assertThat(OnboardingDocumentExtraction.fromJson("{\"kind\": \"PASSPORT\"}").warnings()).isEmpty();
    }

    @Test
    @DisplayName("OnboardingDocumentExtraction parses document-reader JSON output")
    void extractionFromJson() {
        String json = """
            {
              "kind": "ID_CARD",
              "names": ["Tan Wei Ming"],
              "address": "Blk 123 Clementi Ave 3 #05-12 Singapore 120123",
              "dateOfBirth": "1990-05-21",
              "issueDate": "2020-01-15",
              "expiryDate": null,
              "periodTo": null,
              "foundAt": {
                "names": "front, top",
                "dateOfBirth": "front, middle"
              }
            }
            """;

        OnboardingDocumentExtraction doc = OnboardingDocumentExtraction.fromJson(json);

        assertThat(doc).isNotNull();
        assertThat(doc.kind()).isEqualTo("ID_CARD");
        assertThat(doc.names()).containsExactly("Tan Wei Ming");
        assertThat(doc.address()).isEqualTo("Blk 123 Clementi Ave 3 #05-12 Singapore 120123");
        assertThat(doc.dateOfBirth()).isEqualTo(LocalDate.of(1990, 5, 21));
        assertThat(doc.issueDate()).isEqualTo(LocalDate.of(2020, 1, 15));
        assertThat(doc.expiryDate()).isNull();
        assertThat(doc.periodTo()).isNull();
        assertThat(doc.foundAt()).containsEntry("names", "front, top")
            .containsEntry("dateOfBirth", "front, middle");
    }
    @Test
    @DisplayName("NRIC/FIN rule: matching hashes pass, showing only masked values")
    void nricMatchPasses() {
        OnboardingChecks.Check check = nricCheck(MATCHING_NRIC);
        assertThat(check.outcome()).isEqualTo(OnboardingChecks.Outcome.PASS);
        assertThat(check.label()).isEqualTo("NRIC/FIN Match");
        assertThat(check.evidence()).isEqualTo("*****567D matches the client's record");
    }

    @Test
    @DisplayName("NRIC/FIN rule: different hashes fail, naming both masked values")
    void nricMismatchFails() {
        OnboardingChecks.Check check = nricCheck(
            new NricEvidence(CLIENT_HMAC, "567D", IdentityNumberStatus.READ, OTHER_HMAC, "890B"));
        assertThat(check.outcome()).isEqualTo(OnboardingChecks.Outcome.FAIL);
        assertThat(check.evidence()).isEqualTo("The document shows *****890B, the client's record *****567D");
    }

    @Test
    @DisplayName("NRIC/FIN rule: no NRIC on the record, none read, or a wrong check letter is UNKNOWN")
    void nricUnknownOutcomes() {
        assertThat(nricCheck(new NricEvidence(null, null, IdentityNumberStatus.READ, CLIENT_HMAC, "567D")))
            .satisfies(c -> {
                assertThat(c.outcome()).isEqualTo(OnboardingChecks.Outcome.UNKNOWN);
                assertThat(c.evidence()).isEqualTo("No NRIC/FIN on the client's record");
            });
        assertThat(nricCheck(new NricEvidence(CLIENT_HMAC, "567D", IdentityNumberStatus.NOT_FOUND, null, null)))
            .satisfies(c -> {
                assertThat(c.outcome()).isEqualTo(OnboardingChecks.Outcome.UNKNOWN);
                assertThat(c.evidence()).startsWith("No NRIC/FIN was read from the identity document");
            });
        assertThat(nricCheck(new NricEvidence(CLIENT_HMAC, "567D", null, null, null)).outcome())
            .isEqualTo(OnboardingChecks.Outcome.UNKNOWN);
        assertThat(nricCheck(new NricEvidence(CLIENT_HMAC, "567D", IdentityNumberStatus.INVALID_CHECKSUM, null, null)))
            .satisfies(c -> {
                assertThat(c.outcome()).isEqualTo(OnboardingChecks.Outcome.UNKNOWN);
                assertThat(c.evidence()).isEqualTo(
                    "A number was read but its check letter is wrong: misread, or not a genuine card");
            });
    }

    @Test
    @DisplayName("an identity document whose NRIC/FIN is not a PASS goes to manual review")
    void autoApprovalNeedsTheNricToPass() {
        OnboardingDocumentExtraction idDoc = new OnboardingDocumentExtraction(
            "ID_CARD", List.of("Tan Wei Ming"), CLIENT_DOB, null, null, null, null, Map.of());
        OnboardingDocumentExtraction addressDoc = new OnboardingDocumentExtraction(
            "BANK_STATEMENT", List.of("Tan Wei Ming"), null, "123 Clementi Ave 3 #05-12 Singapore 120123",
            TODAY.minusWeeks(2), null, null, Map.of());

        for (NricEvidence nric : List.of(
            NricEvidence.none(),
            new NricEvidence(CLIENT_HMAC, "567D", IdentityNumberStatus.NOT_FOUND, null, null),
            new NricEvidence(CLIENT_HMAC, "567D", IdentityNumberStatus.READ, OTHER_HMAC, "890B"))) {
            OnboardingChecks.VerificationEvaluation evaluation = OnboardingChecks.evaluate(
                idDoc, addressDoc, CLIENT_NAME, CLIENT_DOB, CLIENT_ADDRESS, CLIENT_POSTAL, TODAY, nric);
            assertThat(evaluation.autoApproved()).isFalse();
            assertThat(evaluation.summary()).contains("id.nric=");
        }
    }

    private static OnboardingChecks.Check nricCheck(NricEvidence nric) {
        OnboardingDocumentExtraction doc = new OnboardingDocumentExtraction(
            "ID_CARD", List.of("Tan Wei Ming"), CLIENT_DOB, null, null, null, null, Map.of());
        return OnboardingChecks.checkIdentityDocument(doc, CLIENT_NAME, CLIENT_DOB, TODAY, nric).stream()
            .filter(c -> "nric".equals(c.rule()))
            .findFirst()
            .orElseThrow();
    }
}
