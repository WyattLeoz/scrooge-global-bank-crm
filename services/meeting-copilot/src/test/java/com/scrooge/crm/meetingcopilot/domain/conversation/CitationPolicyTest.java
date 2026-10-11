package com.scrooge.crm.meetingcopilot.domain.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import com.scrooge.crm.meetingcopilot.domain.context.ContextItem;
import com.scrooge.crm.meetingcopilot.domain.context.SourceKind;
import com.scrooge.crm.meetingcopilot.domain.conversation.CitationPolicy.Resolution;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pure rules, no Spring: which looked-up items a reply relied on, and what to say when it did not say. */
class CitationPolicyTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");

    private static ContextItem item(SourceKind kind, String ref) {
        return ContextItem.select(UUID.randomUUID(), UUID.randomUUID(), kind, ref, NOW, "content of " + ref, "title", null, "hash-" + ref, 0);
    }

    private final ContextItem note = item(SourceKind.CRM_NOTE, "note-1");
    private final ContextItem mail = item(SourceKind.GMAIL_THREAD, "msg-9");

    @Test
    void theTagFormatIsTheKindAndTheRefInSquareBrackets() {
        assertThat(CitationPolicy.tag(note)).isEqualTo("[CRM_NOTE note-1]");
    }

    @Test
    void onlyTheItemsTheReplyTagsAreItsSourcesAndTheTagsDisappearFromTheText() {
        Resolution resolution = CitationPolicy.resolve("Mortgage renewed. [CRM_NOTE note-1] Nothing else.", List.of(note, mail));

        assertThat(resolution.cited()).containsExactly(note);
        assertThat(resolution.inferred()).isFalse();
        assertThat(resolution.inventedTagsStripped()).isZero();
        assertThat(resolution.text()).isEqualTo("Mortgage renewed. Nothing else.");
    }

    @Test
    void aTagBeforeThePunctuationLeavesNoStrayGap() {
        assertThat(CitationPolicy.resolve("He agreed [GMAIL_THREAD msg-9].", List.of(note, mail)).text()).isEqualTo("He agreed.");
    }

    @Test
    void aReplyThatTagsNothingKeepsEverythingLookedUpAndSaysTheSourcesWereInferred() {
        Resolution resolution = CitationPolicy.resolve("A plain answer with no tags.", List.of(note, mail));

        assertThat(resolution.cited()).containsExactly(note, mail);
        assertThat(resolution.inferred()).as("nothing was tagged, so these are 'consulted', not 'relied on'").isTrue();
        assertThat(resolution.inventedTagsStripped()).isZero();
        assertThat(resolution.text()).isEqualTo("A plain answer with no tags.");
    }

    @Test
    void aTagThatNamesNothingLookedUpIsRemovedCountedAndNeverBecomesASource() {
        Resolution resolution = CitationPolicy.resolve("A fact. [CRM_NOTE ghost]", List.of(note));

        assertThat(resolution.text()).isEqualTo("A fact.");
        assertThat(resolution.inventedTagsStripped()).isEqualTo(1);
        assertThat(resolution.cited()).as("the invented tag names nothing, so the fallback applies").containsExactly(note);
        assertThat(resolution.inferred()).isTrue();
    }

    @Test
    void validTagsAreNotCountedAsInventedEvenWhenAnInventedOneSitsBesideThem() {
        Resolution resolution = CitationPolicy.resolve("One [CRM_NOTE note-1] two [GMAIL_THREAD msg-9] three [CALENDAR_EVENT nope]", List.of(note, mail));

        assertThat(resolution.inventedTagsStripped()).isEqualTo(1);
        assertThat(resolution.cited()).containsExactly(note, mail);
        assertThat(resolution.inferred()).isFalse();
        assertThat(resolution.text()).isEqualTo("One two three");
    }

    @Test
    void nothingLookedUpMeansNothingCitedAndNothingInferredEvenIfTheReplyInventsATag() {
        Resolution resolution = CitationPolicy.resolve("Hello [CRM_NOTE ghost]", List.of());

        assertThat(resolution.cited()).isEmpty();
        assertThat(resolution.inferred()).isFalse();
        assertThat(resolution.inventedTagsStripped()).isEqualTo(1);
        assertThat(resolution.text()).isEqualTo("Hello");
    }

    @Test
    void theSameTagTwiceCitesTheItemOnce() {
        Resolution resolution = CitationPolicy.resolve("A [CRM_NOTE note-1] and again [CRM_NOTE note-1]", List.of(note, mail));

        assertThat(resolution.cited()).containsExactly(note);
        assertThat(resolution.inventedTagsStripped()).isZero();
    }

    @Test
    void ordinaryBracketsAreLeftAloneBecauseOnlyTagsOfAKnownKindAreRemoved() {
        String reply = "See [link] and footnote [1], plus [NOT_A_KIND x].";

        assertThat(CitationPolicy.resolve(reply, List.of(note)).text()).isEqualTo(reply);
    }
}
