package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.Test;

class DocumentExtractorTest {

    /** Gives the scripted answers in turn and records what it was sent. */
    static final class Scripted implements DocumentModelPort {
        final Deque<Object> answers;
        final List<String> instructions = new ArrayList<>();
        final List<String> types = new ArrayList<>();

        Scripted(Object... answers) {
            this.answers = new ArrayDeque<>(List.of(answers));
        }

        public boolean isEnabled() { return true; }

        public String modelId() { return "test-model"; }

        public String read(String systemPrompt, String instruction, byte[] file, String mimeType) {
            instructions.add(instruction);
            types.add(mimeType);
            Object next = answers.removeFirst();
            if (next instanceof RuntimeException e) throw e;
            return (String) next;
        }
    }

    static final String BILL = """
        Here is what I found:
        {"kind": "utility_bill", "issuer": "Lion City Utilities", "names": ["MR TAN WEI MING", "S1234567D"],
         "address": "Blk 412 Bedok North Ave 2 #05-118 Singapore 460412", "issueDate": "2026-10-02", "expiryDate": null,
         "periodFrom": "2026-09-01", "periodTo": "30/09/2026",
         "transactions": [{"date": "2026-09-15", "description": "Payment ref A1234567", "amount": "-120.50"}],
         "requestedAddress": "Blk 412 Bedok North Ave 2 #05-118, 460412", "requestedName": null,
         "foundAt": {"address": "page 1, top left", "issueDate": "page 1, top right"}}""";

    @Test
    void theModelsAnswerBecomesFixedFieldsWithIdentityNumbersMasked() {
        Scripted model = new Scripted(BILL);
        var outcome = new DocumentExtractor(model).extract(new byte[100], "application/pdf; name=bill.pdf", "New address",
            "I moved to Blk 412 Bedok North Ave 2 #05-118, 460412. See bill.");

        assertThat(outcome.status()).isEqualTo(ReadingStatus.READ);
        Extraction doc = outcome.extraction();
        assertThat(doc.kind()).isEqualTo(DocumentKind.UTILITY_BILL);
        assertThat(doc.names()).containsExactly("MR TAN WEI MING", "S****567D");
        assertThat(doc.issueDate()).isEqualTo(LocalDate.of(2026, 10, 2));
        assertThat(doc.periodTo()).isNull();  // not in the asked form, so not read
        assertThat(doc.transactions().getFirst().amount()).isEqualByComparingTo(new BigDecimal("-120.50"));
        assertThat(doc.transactions().getFirst().description()).isEqualTo("Payment ref [number withheld]");
        assertThat(doc.foundAt()).containsEntry("address", "page 1, top left");
        assertThat(model.types).containsExactly("application/pdf");
        assertThat(model.instructions.getFirst()).contains("<email>\nSubject: New address\n\nI moved to Blk 412");
        // Taken from the email's own postal code and unit, not from the model.
        assertThat(doc.requestedAddress()).isEqualTo("#05-118, Singapore 460412");
    }

    @Test
    void aRequestedAddressOrNameIsKeptOnlyWhenTheEmailSaysIt() {
        // The model copied the bill's address in as the one asked for; the email's own postal code wins.
        var copied = new DocumentExtractor(new Scripted(BILL)).extract(new byte[1], "application/pdf", "Moving",
            "Please change my address to 10 Tampines Street 81, Singapore 520010.");
        assertThat(copied.extraction().requestedAddress()).isEqualTo("Singapore 520010");
        // With an old and a new postal code in the email, only the model's answer can say which; it must be one of them.
        var twoCodes = new DocumentExtractor(new Scripted(BILL)).extract(new byte[1], "application/pdf", "Moving",
            "I have moved from 150023 to 520010.");
        assertThat(twoCodes.extraction().requestedAddress()).isNull();

        String named = BILL.replace("\"requestedName\": null", "\"requestedName\": \"Tan Mei Ling\"");
        assertThat(new DocumentExtractor(new Scripted(named)).extract(new byte[1], "application/pdf", "Name", "My new name is Tan Mei Ling.")
            .extraction().requestedName()).isEqualTo("Tan Mei Ling");
        assertThat(new DocumentExtractor(new Scripted(named)).extract(new byte[1], "application/pdf", "Name", "Please update my name.")
            .extraction().requestedName()).isNull();
    }

    @Test
    void forANameChangeDocumentTheNewNameIsAskedOfTheTextModelAndCheckedAgainstTheEmail() {
        String deedPoll = "{\"kind\": \"DEED_POLL\", \"names\": [\"TAN MEI LING\", \"LIM MEI LING\"], \"requestedName\": null}";
        var text = org.mockito.Mockito.mock(com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort.class);
        org.mockito.Mockito.when(text.isEnabled()).thenReturn(true);
        org.mockito.Mockito.when(text.complete(org.mockito.ArgumentMatchers.eq(DocumentExtractor.NEW_NAME_PROMPT), org.mockito.ArgumentMatchers.contains("Tan Mei Ling")))
            .thenReturn("{\"newName\": \"Tan Mei Ling\"}");
        var doc = new DocumentExtractor(new Scripted(deedPoll), text).extract(new byte[1], "application/pdf", "Name", "Please change my name to Tan Mei Ling.")
            .extraction();
        assertThat(doc.requestedName()).isEqualTo("Tan Mei Ling");

        org.mockito.Mockito.when(text.complete(org.mockito.ArgumentMatchers.eq(DocumentExtractor.NEW_NAME_PROMPT), org.mockito.ArgumentMatchers.contains("update my name")))
            .thenReturn("{\"newName\": \"Tan Mei Ling\"}");
        assertThat(new DocumentExtractor(new Scripted(deedPoll), text).extract(new byte[1], "application/pdf", "Name", "Please update my name.")
            .extraction().requestedName()).isNull();  // a name the email never says is not kept
    }

    @Test
    void placesTheModelDidNotFindAreDropped() {
        String vague = BILL.replace("\"issueDate\": \"page 1, top right\"", "\"issueDate\": \"...\"");
        var doc = new DocumentExtractor(new Scripted(vague)).extract(new byte[1], "application/pdf", "s", "Moved to 460412").extraction();
        assertThat(doc.foundAt()).containsOnlyKeys("address");
    }

    @Test
    void theWordNullWhereAValueShouldBeIsTakenAsNotFound() {
        String nulls = BILL.replace("\"names\": [\"MR TAN WEI MING\", \"S1234567D\"]", "\"names\": [\"null\", \"MR TAN WEI MING\"]")
            .replace("\"issueDate\": \"page 1, top right\"", "\"issueDate\": \"null\"");
        var doc = new DocumentExtractor(new Scripted(nulls)).extract(new byte[1], "application/pdf", "s", "Moved to 460412").extraction();
        assertThat(doc.names()).containsExactly("MR TAN WEI MING");
        assertThat(doc.foundAt()).containsOnlyKeys("address");
    }

    @Test
    void anUnusableAnswerIsAskedForOnceMoreThenTheReadFails() {
        Scripted once = new Scripted("Sorry, I cannot help with that.", BILL);
        assertThat(new DocumentExtractor(once).extract(new byte[10], "image/png", "s", "b").status()).isEqualTo(ReadingStatus.READ);
        assertThat(once.instructions.get(1)).contains("Your last answer could not be used: it held no JSON object.");

        Scripted twice = new Scripted("{\"kind\": \"INVOICE\"}", "not json {");
        var failed = new DocumentExtractor(twice).extract(new byte[10], "image/png", "s", "b");
        assertThat(failed.status()).isEqualTo(ReadingStatus.FAILED);
        assertThat(twice.instructions.get(1)).contains("kind was missing or not one of the listed kinds.");
    }

    @Test
    void filesTheModelCannotTakeAreNotSentAndAFailedCallSaysTryAgain() {
        Scripted none = new Scripted();
        var extractor = new DocumentExtractor(none);
        assertThat(extractor.extract(new byte[10], "image/tiff", "s", "b").status()).isEqualTo(ReadingStatus.UNSUPPORTED);
        assertThat(extractor.extract(new byte[4_600_000], "application/pdf", "s", "b").detail()).startsWith("Too large to read");
        assertThat(none.instructions).isEmpty();

        var down = new DocumentExtractor(new Scripted(new IllegalStateException("throttled"))).extract(new byte[10], "image/jpeg", "s", "b");
        assertThat(down.status()).isEqualTo(ReadingStatus.FAILED);
        assertThat(down.detail()).contains("Try again shortly");
    }
}
