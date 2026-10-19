package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import org.junit.jupiter.api.Test;

class DocumentAnalysisTest {

    private static final String NRIC_CARD = """
        REPUBLIC OF SINGAPORE
        IDENTITY CARD NO. S1234567D
        Name
        TAN WEI MING
        Race CHINESE
        Date of birth 01-02-1990 Sex M
        Country of birth SINGAPORE
        """;

    private static final String UTILITY_BILL = """
        SP Group
        Utilities Bill
        Bill date 05 Oct 2026
        Service address
        10 Marina Boulevard #12-01
        Singapore 018983
        Amount due S$ 123.45
        """;

    private static final String CARD_STATEMENT = """
        Credit Card Statement
        Statement date 30/09/2026
        Card No. xxxx-xxxx-xxxx-1234
        12/09 AMAZON MARKETPLACE SGD 89.90
        15/09 GRAB *TRIP $ 1,234.50
        """;

    @Test
    void anIdentityCardIsRecognisedAndItsNumberIsMasked() {
        DocumentAnalysis.Result result = DocumentAnalysis.analyse(NRIC_CARD, RequestCategory.PERSONAL_DETAILS_CHANGE);

        assertThat(result.type()).isEqualTo(DocumentType.IDENTITY);
        assertThat(result.suggested()).isEqualTo(RequirementCode.IDENTITY_DOCUMENT);
        assertThat(result.fields()).contains(new DocumentAnalysis.Field("NRIC/FIN", "S****567D"),
            new DocumentAnalysis.Field("Name", "TAN WEI MING"));
        assertThat(result.excerpt()).contains("S****567D").doesNotContain("S1234567D");
        assertThat(result.fields()).noneMatch(field -> field.value().contains("1234567"));
    }

    @Test
    void aUtilityBillIsProofOfAddressWithTheAddressAndAmount() {
        DocumentAnalysis.Result result = DocumentAnalysis.analyse(UTILITY_BILL, RequestCategory.PERSONAL_DETAILS_CHANGE);

        assertThat(result.type()).isEqualTo(DocumentType.ADDRESS_PROOF);
        assertThat(result.suggested()).isEqualTo(RequirementCode.PROOF_OF_NEW_DETAILS);
        assertThat(result.fields()).contains(
            new DocumentAnalysis.Field("Address", "10 Marina Boulevard #12-01, Singapore 018983"),
            new DocumentAnalysis.Field("Date", "05 Oct 2026"),
            new DocumentAnalysis.Field("Amount", "S$123.45"));
    }

    @Test
    void aStatementSatisfiesTheDisputeStatementRequirement() {
        DocumentAnalysis.Result result = DocumentAnalysis.analyse(CARD_STATEMENT, RequestCategory.TRANSACTION_DISPUTE);

        assertThat(result.type()).isEqualTo(DocumentType.STATEMENT);
        assertThat(result.suggested()).isEqualTo(RequirementCode.STATEMENT);
        assertThat(result.fields()).extracting(DocumentAnalysis.Field::label).contains("Date", "Amount");
    }

    @Test
    void suggestionsOnlyNameItemsOnThatCasesChecklist() {
        assertThat(DocumentAnalysis.analyse(CARD_STATEMENT, RequestCategory.PERSONAL_DETAILS_CHANGE).suggested()).isNull();
        assertThat(DocumentAnalysis.analyse(NRIC_CARD, RequestCategory.TRANSACTION_DISPUTE).suggested()).isNull();
        assertThat(DocumentAnalysis.analyse(NRIC_CARD, RequestCategory.GENERAL_ENQUIRY).suggested()).isNull();
    }

    @Test
    void unrecognisedTextIsOtherWithNoSuggestion() {
        DocumentAnalysis.Result result = DocumentAnalysis.analyse("Thank you for your letter.", RequestCategory.PERSONAL_DETAILS_CHANGE);

        assertThat(result.type()).isEqualTo(DocumentType.OTHER);
        assertThat(result.suggested()).isNull();
        assertThat(result.fields()).isEmpty();
    }

    @Test
    void longTextIsShortenedAndEmptyTextIsSafe() {
        assertThat(DocumentAnalysis.analyse("x".repeat(5000), RequestCategory.GENERAL_ENQUIRY).excerpt())
            .hasSize(DocumentAnalysis.EXCERPT_CHARS + 1);
        assertThat(DocumentAnalysis.analyse(null, RequestCategory.GENERAL_ENQUIRY).type()).isEqualTo(DocumentType.OTHER);
    }
}
