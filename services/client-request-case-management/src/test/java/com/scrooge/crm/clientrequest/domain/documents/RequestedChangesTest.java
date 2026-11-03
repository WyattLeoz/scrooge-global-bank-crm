package com.scrooge.crm.clientrequest.domain.documents;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.scrooge.crm.clientrequest.domain.classification.LanguageModelPort;
import com.scrooge.crm.clientrequest.infrastructure.classification.MeteredBedrock;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RequestedChangesTest {

    /** What the document reader sends back: the document only, never a requested change. */
    static Extraction read(DocumentKind kind, String... names) {
        return new Extraction(kind, List.of(names), "Blk 412 Bedok North Ave 2 #05-118 Singapore 460412", null, null, null, null, null,
            List.of(), null, null, Map.of());
    }

    @Test
    void theRequestedAddressComesFromTheEmailsOwnPostalCode() {
        RequestedChanges changes = new RequestedChanges(null);
        assertThat(changes.add(read(DocumentKind.UTILITY_BILL, "TAN WEI MING"), "New address\nI moved to Blk 412 Bedok North Ave 2 #05-118, 460412.")
            .requestedAddress()).isEqualTo("#05-118, Singapore 460412");
        assertThat(changes.add(read(DocumentKind.UTILITY_BILL), "Moving\nPlease change my address to 10 Tampines Street 81, Singapore 520010.")
            .requestedAddress()).isEqualTo("Singapore 520010");
        // An old and a new postal code: the email alone cannot say which is new, so none is taken.
        assertThat(changes.add(read(DocumentKind.UTILITY_BILL), "Moving\nI have moved from 150023 to 520010.").requestedAddress()).isNull();
    }

    @Test
    void forANameChangeDocumentTheNewNameIsAskedOfTheTextModelAndCheckedAgainstTheEmail() {
        LanguageModelPort text = mock(LanguageModelPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        when(text.isEnabled()).thenReturn(true);
        when(text.complete(eq(RequestedChanges.NEW_NAME_PROMPT), contains("Tan Mei Ling"), anyInt(), anyDouble())).thenReturn("{\"newName\": \"Tan Mei Ling\"}");
        when(text.complete(eq(RequestedChanges.NEW_NAME_PROMPT), contains("update my name"), anyInt(), anyDouble())).thenReturn("{\"newName\": \"Tan Mei Ling\"}");
        RequestedChanges changes = new RequestedChanges(text);

        assertThat(changes.add(read(DocumentKind.DEED_POLL, "TAN MEI LING", "LIM MEI LING"), "Name\nPlease change my name to Tan Mei Ling.")
            .requestedName()).isEqualTo("Tan Mei Ling");
        // A name the email never says is not kept.
        assertThat(changes.add(read(DocumentKind.DEED_POLL, "TAN MEI LING"), "Name\nPlease update my name.").requestedName()).isNull();
    }

    @Test
    void theTextModelIsOnlyAskedForNameChangeDocuments() {
        LanguageModelPort text = mock(LanguageModelPort.class, org.mockito.Mockito.CALLS_REAL_METHODS);
        new RequestedChanges(text).add(read(DocumentKind.UTILITY_BILL, "TAN WEI MING"), "Name\nMy new name is Tan Mei Ling.");
        verifyNoInteractions(text);
    }

    @Test
    void identityNumbersInAnAnswerAreMasked() {
        assertThat(RequestedChanges.clean("Tan Mei Ling S1234567D")).isEqualTo("Tan Mei Ling S****567D");
        assertThat(RequestedChanges.clean("passport K1234567")).isEqualTo("passport [number withheld]");
        assertThat(RequestedChanges.clean(" null ")).isNull();
    }

    @Test
    void eachNewNameReadingWritesOneMetricLineWithItsOutcome() {
        MeteredBedrock bedrock = new MeteredBedrock().answers("{\"newName\": \"Tan Mei Ling\"}", "{\"newName\": \"Lim Ah Kow\"}");
        RequestedChanges changes = new RequestedChanges(bedrock.model());
        assertThat(changes.add(read(DocumentKind.DEED_POLL, "TAN MEI LING"), "Name\nPlease change my name to Tan Mei Ling.")
            .requestedName()).isEqualTo("Tan Mei Ling");
        // A name the email never says is rejected by the check.
        assertThat(changes.add(read(DocumentKind.DEED_POLL, "TAN MEI LING"), "Name\nPlease change my name to Tan Mei Ling.")
            .requestedName()).isNull();
        assertThat(bedrock.outcomes("name-change")).containsExactly("ok", "blocked");

        MeteredBedrock down = new MeteredBedrock().fails(MeteredBedrock.unavailable());
        assertThat(new RequestedChanges(down.model()).add(read(DocumentKind.DEED_POLL, "TAN MEI LING"),
            "Name\nPlease change my name to Tan Mei Ling.").requestedName()).isNull();
        assertThat(down.outcomes("name-change")).containsExactly("fallback");
    }
}
