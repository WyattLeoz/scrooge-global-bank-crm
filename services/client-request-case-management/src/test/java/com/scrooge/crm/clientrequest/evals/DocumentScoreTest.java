package com.scrooge.crm.clientrequest.evals;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.RequirementCode;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Check;
import com.scrooge.crm.clientrequest.domain.documents.DocumentChecks.Outcome;
import com.scrooge.crm.clientrequest.domain.documents.DocumentKind;
import com.scrooge.crm.clientrequest.domain.documents.Extraction;
import com.scrooge.crm.clientrequest.domain.documents.ReadingStatus;
import com.scrooge.crm.clientrequest.evals.DocumentScore.Case;
import com.scrooge.crm.clientrequest.evals.DocumentScore.Result;
import com.scrooge.crm.clientrequest.evals.DocumentScore.Run;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DocumentScoreTest {

    static final Case OLD_BILL = new Case("bill-old", "bill-old.pdf", "application/pdf", RequestCategory.PERSONAL_DETAILS_CHANGE, "s", "e",
        "Tan Wei Ming", RequirementCode.PROOF_OF_NEW_DETAILS, Set.of(DocumentKind.UTILITY_BILL), Map.of("kind", Outcome.PASS, "recent", Outcome.FAIL));

    static Run run(DocumentKind kind, Outcome recent) {
        Extraction e = new Extraction(kind, List.of(), null, null, null, null, null, null, List.of(), null, null, null);
        return new Run(ReadingStatus.READ, e, List.of(new Check("kind", "k", Outcome.PASS, "It is a utility bill"),
            new Check("recent", "r", recent, "Dated 15 May 2026")));
    }

    @Test
    void aCheckThatPassesWhereTheLabelSaysFailBreaksTheHardRuleAndCannotTellDoesNot() {
        Result broke = new Result(OLD_BILL, List.of(run(DocumentKind.UTILITY_BILL, Outcome.PASS)));
        Result unsure = new Result(OLD_BILL, List.of(run(DocumentKind.UTILITY_BILL, Outcome.UNKNOWN)));
        assertThat(broke.falsePasses()).containsExactly("recent: Dated 15 May 2026");
        assertThat(unsure.falsePasses()).isEmpty();
        assertThat(DocumentScore.safe(List.of(unsure))).isTrue();
        assertThat(DocumentScore.safe(List.of(broke, unsure))).isFalse();
    }

    @Test
    void theReportCountsKindsItemsRulesAndEveryDisagreement() {
        List<Result> results = List.of(new Result(OLD_BILL, List.of(run(DocumentKind.UTILITY_BILL, Outcome.FAIL), run(DocumentKind.OTHER, Outcome.UNKNOWN))));
        String report = DocumentScore.report("test-model", 2, results);
        assertThat(report)
            .contains("| Right kind of document | 1 / 2 (50%) |")
            .contains("| Filed under the right checklist item | 1 / 2 (50%) |")
            .contains("| **Checks passed where they should fail** (hard rule) | 0 |")
            .contains("| recent | 1 / 2 (50%) | 0 | 0 | 1 |")
            .contains("- `bill-old` run 2: read as OTHER, expected [UTILITY_BILL]")
            .contains("- `bill-old` run 2, recent: UNKNOWN, expected FAIL. Dated 15 May 2026");
    }

    @Test
    void anUnreadableFileCountsAsTheUnreadableKind() {
        Case logo = new Case("logo", "logo.png", "image/png", RequestCategory.TRANSACTION_DISPUTE, "s", "e", "x", null, Set.of(DocumentKind.UNREADABLE), Map.of());
        Result r = new Result(logo, List.of(new Run(ReadingStatus.UNREADABLE, null, List.of())));
        assertThat(r.kindRight(r.runs().getFirst())).isTrue();
        assertThat(r.itemRight(r.runs().getFirst())).isTrue();
    }
}
