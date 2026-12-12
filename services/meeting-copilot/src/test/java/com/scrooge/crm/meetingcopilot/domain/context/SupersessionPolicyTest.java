package com.scrooge.crm.meetingcopilot.domain.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Pure rules, no Spring: of the rows that describe one source, which is still current. */
class SupersessionPolicyTest {

    private static final Instant NOW = Instant.parse("2026-01-15T09:00:00Z");
    private static final UUID SNAPSHOT = UUID.randomUUID();

    private final SupersessionPolicy policy = new SupersessionPolicy();

    private static ContextItem row(SourceKind kind, String ref, String content, int ordinal) {
        return ContextItem.select(UUID.randomUUID(), SNAPSHOT, kind, ref, NOW, content, "title", null, "hash-" + content, ordinal);
    }

    private final ContextItem snippet = row(SourceKind.GMAIL_THREAD, "msg-1", "snippet", 0);
    private final ContextItem note = row(SourceKind.CRM_NOTE, "msg-1", "a CRM note that happens to share the ref", 1);
    private final ContextItem body = row(SourceKind.GMAIL_THREAD, "msg-1", "full body", 2);
    private final ContextItem other = row(SourceKind.GMAIL_THREAD, "msg-2", "another message", 3);

    @Test
    void onlyTheNewestRowForAKindAndRefIsLiveAndTheOlderOnesAreSuperseded() {
        List<ContextItem> rows = List.of(snippet, note, body, other);

        assertThat(policy.supersededIds(rows)).containsExactly(snippet.id());
        assertThat(policy.live(rows)).containsExactly(note, body, other);
    }

    @Test
    void theOrdinalNotTheListOrderDecidesWhichRowIsNewest() {
        assertThat(policy.supersededIds(List.of(body, other, note, snippet))).containsExactly(snippet.id());
    }

    @Test
    void theSameRefUnderADifferentKindIsAnotherSourceNotADuplicate() {
        assertThat(policy.supersededIds(List.of(snippet, note))).isEmpty();
    }

    @Test
    void severalOlderRowsAreAllSuperseded() {
        ContextItem v1 = row(SourceKind.CALENDAR_EVENT, "evt-1", "v1", 0);
        ContextItem v2 = row(SourceKind.CALENDAR_EVENT, "evt-1", "v2", 1);
        ContextItem v3 = row(SourceKind.CALENDAR_EVENT, "evt-1", "v3", 2);

        assertThat(policy.supersededIds(List.of(v1, v2, v3))).containsExactlyInAnyOrder(v1.id(), v2.id());
        assertThat(policy.live(List.of(v1, v2, v3))).containsExactly(v3);
    }

    @Test
    void nothingGatheredMeansNothingSuperseded() {
        assertThat(policy.supersededIds(List.of())).isEmpty();
        assertThat(policy.live(List.of())).isEmpty();
    }

    @Test
    void thePoolLeavesOutALiveRowThatAFetchedCandidateRefreshesSoItsOldContentTakesNoBudget() {
        ContextCandidate refreshed = new ContextCandidate(SourceKind.GMAIL_THREAD, "msg-1", NOW, "newer body");

        List<ContextCandidate> pool = policy.pool(List.of(body, other), List.of(refreshed));

        assertThat(pool).extracting(ContextCandidate::content).containsExactly("another message", "newer body");
    }

    @Test
    void thePoolNeverContainsASupersededRowAndKeepsLiveOnesTheFetchDidNotTouch() {
        ContextCandidate fresh = new ContextCandidate(SourceKind.GMAIL_THREAD, "msg-3", NOW, "brand new");

        List<ContextCandidate> pool = policy.pool(List.of(snippet, note, body, other), List.of(fresh));

        assertThat(pool).extracting(ContextCandidate::content)
                .containsExactly(note.content(), body.content(), other.content(), "brand new");
        assertThat(pool).extracting(ContextCandidate::content).doesNotContain("snippet");
    }
}
