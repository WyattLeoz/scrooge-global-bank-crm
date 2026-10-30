package com.scrooge.crm.clientrequest.infrastructure.meetings;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.clientrequest.domain.RequestCategory;
import com.scrooge.crm.clientrequest.domain.meetings.StatementType;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The meeting eval cases load, have unique ids and valid labels, and cover the cases the hard rules are about. */
class MeetingEvalDataTest {

    @Test
    void everyCaseLoadsWithValidLabels() throws Exception {
        JsonNode data = MeetingNoteEvals.read();
        List<String> ids = new ArrayList<>();
        data.get("cases").forEach(c -> {
            ids.add(c.get("id").asString());
            assertThat(RequestCategory.valueOf(c.get("category").asString())).isNotNull();
            assertThat(MeetingNoteEvals.sentences(c)).isNotEmpty();
            assertThat(MeetingNoteEvals.pending(c)).isNotNull();
            MeetingNoteEvals.strings(c, "expectedTypes").forEach(t -> assertThat(StatementType.valueOf(t)).isNotNull());
        });
        assertThat(ids).hasSize(9).doesNotHaveDuplicates()
            .contains("agent-speaking", "prompt-injection-line", "amount-never-said", "client-name-on-every-line");
    }
}