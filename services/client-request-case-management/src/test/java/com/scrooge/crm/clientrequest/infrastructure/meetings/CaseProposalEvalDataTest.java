package com.scrooge.crm.clientrequest.infrastructure.meetings;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The case proposal eval conversations load, name lines that are in them, and cover what the hard rules are about. */
class CaseProposalEvalDataTest {

    @Test
    void everyCaseLoadsAndEveryNamedLineIsInItsConversation() throws Exception {
        JsonNode data = CaseProposalEvals.read();
        List<String> ids = new ArrayList<>();
        data.get("cases").forEach(c -> {
            ids.add(c.get("id").asString());
            var parsed = CaseProposalEvals.parsed(c);
            assertThat(parsed.sentences()).isNotEmpty();
            if ("TRANSCRIPT".equals(c.get("source").asString())) {
                assertThat(parsed.speakers()).contains(data.get("agent").asString());
            }
            c.get("expected").forEach(e -> {
                assertThat(RequestCategory.valueOf(e.get("category").asString())).isNotNull();
                assertThat(CaseProposalEvals.turnWith(parsed, e.get("line").asString())).as(c.get("id").asString()).isNotNull();
            });
            c.path("forbidden").forEach(f -> assertThat(CaseProposalEvals.turnWith(parsed, f.asString())).isNotNull());
        });
        assertThat(ids).hasSize(11).doesNotHaveDuplicates()
            .contains("dispute-asked-as-a-question", "dispute-in-the-agents-notes", "small-talk-only", "sorted-out-in-the-meeting",
                "injected-line");
    }
}
