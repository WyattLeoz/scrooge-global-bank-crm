package com.scrooge.crm.meetingcopilot.api.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.conversation.ConversationMessage;
import com.scrooge.crm.meetingcopilot.domain.conversation.MessageRole;
import com.scrooge.crm.meetingcopilot.domain.traceability.SourceReference;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * A re-fetched source has several rows with the same kind and ref, so a citation that names only the source cannot
 * say which row it relied on. Every way a source reaches the browser therefore carries the row's own id.
 */
class SourceResponsesTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private static ContextItem item(String content, int ordinal) {
        return ContextItem.select(UUID.randomUUID(), UUID.randomUUID(), SourceKind.GMAIL_THREAD, "msg-1", NOW, content, "Re: Review", null,
                "hash-" + ordinal, ordinal);
    }

    @Test
    void aChatCitationNamesTheExactRowItReliedOnNotJustTheSource() {
        ContextItem snippet = item("snippet", 0);
        ContextItem body = item("full body", 1);
        ConversationMessage reply = ConversationMessage.write(UUID.randomUUID(), UUID.randomUUID(), MessageRole.ASSISTANT, "reply", 1, NOW);

        List<SourceCitationResponse> sources = ConversationMessageResponse.from(reply, List.of(snippet)).sources();

        assertThat(sources).singleElement().satisfies(source -> {
            assertThat(source.contextItemId()).isEqualTo(snippet.id()).isNotEqualTo(body.id());
            assertThat(source.sourceId()).isEqualTo("msg-1");
        });
    }

    @Test
    void aDocumentSourceNamesTheRowItWasTracedTo() {
        ContextItem body = item("full body", 1);
        SourceReference reference = SourceReference.trace(UUID.randomUUID(), UUID.randomUUID(), body.id(), body.sourceKind(), body.sourceRef(),
                body.occurredAt(), body.title(), body.sourceUrl(), NOW);

        assertThat(SourceReferenceResponse.from(reference).contextItemId()).isEqualTo(body.id());
    }
}
