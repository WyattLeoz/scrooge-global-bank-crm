package com.scrooge.crm.clientrequest.infrastructure.documents;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Every labelled document is there, and every label names a rule DocumentChecks applies to its checklist item. */
class DocumentEvalDataTest {

    static final Set<String> RULES = Set.of("kind", "name", "recent", "address", "expiry", "party", "spouse-surname", "new-name", "transaction");

    @Test
    void everyDocumentExistsAndEveryLabelIsARealRule() throws Exception {
        var labels = DocumentEvals.read("document-cases.json");
        assertThat(labels.get("labeller").asString()).isEqualTo("claude-reference");
        Set<String> ids = new HashSet<>();
        for (var c : labels.get("cases")) {
            assertThat(ids.add(c.get("id").asString())).as("unique id %s", c.get("id")).isTrue();
            assertThat(DocumentEvals.bytes("documents/" + c.get("file").asString())).isNotEmpty();
            c.get("expect").properties().forEach(e -> assertThat(RULES).contains(e.getKey()));
        }
        assertThat(ids).hasSizeGreaterThanOrEqualTo(30);
    }
}
